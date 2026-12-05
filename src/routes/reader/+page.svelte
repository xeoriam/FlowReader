<script lang="ts">
  import { invoke } from "@tauri-apps/api/core";
  import { goto } from "$app/navigation";
  import { page } from "$app/stores";
  import { onDestroy, onMount, tick } from "svelte";
  import { currentBook, currentDoc } from "$lib/store";
  import {
    buildCharStream,
    charDelayMs,
    createMeasurer,
    DEFAULT_WPM,
    FocusStepper,
    lineDurationSecs,
    nextReadable,
    splitFocusUnits,
    unitDelayMs,
    wrapDocument,
    wpmAtSpeed,
    type CharStream,
  } from "$lib/reader";
  import { AMBIENCE_DEFS, AmbienceMixer, type AmbienceId } from "$lib/ambience";
  import { VOICE_OPTIONS, VoiceTts, type LoadProgress, type TtsDiagnostics, type TtsLang } from "$lib/tts";
  import { applyNightTheme, getNightAuto, resolveNight, setNightAuto, setNightManual } from "$lib/night";
  import Icon from "$lib/Icon.svelte";
  import Slider from "$lib/Slider.svelte";
  import type { IconName } from "$lib/icons";
  import type { FlowDocument, NodeState, ReaderLine, ReviewNode } from "$lib/types";

  // ---------- 字体选项（v2 §2.2：收进一个按钮格子，功能不减） ----------
  const FONTS = [
    { key: "song", label: "宋体", family: '"Noto Serif SC", "Songti SC", serif' },
    { key: "hei", label: "黑体", family: '"PingFang SC", "Microsoft YaHei", "Noto Sans SC", sans-serif' },
    { key: "kai", label: "楷体", family: '"Kaiti SC", "KaiTi", "STKaiti", serif' },
    { key: "yuan", label: "圆体", family: '"Yuanti SC", "YouYuan", "Noto Sans SC", sans-serif' },
  ];
  const FONT_CSS: Record<string, string> = Object.fromEntries(
    FONTS.map((f) => [f.key, f.family]),
  );
  const FONT_LABEL: Record<string, string> = Object.fromEntries(
    FONTS.map((f) => [f.key, f.label]),
  );
  const FONT_PREF_KEY = "flowreader-font";
  const VOICE_ZH_KEY = "flowreader-voice-zh";
  const VOICE_EN_KEY = "flowreader-voice-en";

  // 氛围音图标（v3 §5：线条图标，emoji 全部去掉；v4 补新声音图标；v4.1 下架噪声类图标）
  const AMB_ICON: Record<AmbienceId, IconName> = {
    rain: "rain",
    ocean: "ocean",
    fire: "fire",
    wind: "wind",
    forest: "forest",
    river: "river",
    cave: "cave",
    night: "night",
    desert: "desert",
    city: "city",
    dungeon: "dungeon",
    roof: "roof",
    cafe: "cafe",
    storm: "storm",
  };

  // ---------- 状态 ----------
  let doc: FlowDocument | null = null;
  let lines: ReaderLine[] = [];
  let index = $state(0);
  let playing = $state(false);
  let speed = $state(1.2);
  let fontKey = $state("song");
  let fontSize = $state(22);
  let ttsOn = $state(true);
  let ttsLangPref = $state<"auto" | "zh" | "en">("auto");
  let ttsVoiceZh = $state("piper-huayan");
  let ttsVoiceEn = $state("kokoro-heart");
  let ttsLoad = $state<LoadProgress | null>(null);
  let ttsFallback = $state(false);
  let loading = $state(true);
  let error = $state("");
  let orientation = $state<"portrait" | "landscape">("portrait");
  let bookId = $state("politics-2027");
  let bookTitle = $state("");

  // v2 §2：字体面板 + 顶部轻量 toast
  let fontPanelOpen = $state(false);
  let toastMsg = $state("");
  let toastKey = $state(0);
  let toastTimer: ReturnType<typeof setTimeout> | null = null;

  // v2 §1：氛围音
  const amb = new AmbienceMixer();
  let ambActive = $state<Record<string, number>>({});
  let ambMuted = $state(false);

  // v2 §5：目录/回顾抽屉 + 节点改名/删除（本会话内有效）
  let drawerOpen = $state(false);
  let drawerTab = $state<"chapters" | "nodes">("chapters");
  let nodeNames = $state<Record<string, string>>({});
  let nodeDeleted = $state<string[]>([]);
  let renamingNode = $state<string | null>(null);
  let nodeFileInput: HTMLInputElement | null = $state(null);

  // v3 §3：底部栏收起态（只留一行最小控制条）
  let dockOpen = $state(true);

  // v3 §2：逐字焦点（当前行按字/词切分，焦点逐单元滑动）
  let focusUnit = $state(0);
  // v4 §3：焦点单步推进器——目标再远也一次只走一个单元，绝不跳段。
  const focusStepper = new FocusStepper(0, (i) => {
    focusUnit = i;
  });

  // v2 §4 + v3 §4：简约模式（单行传送带）
  let minimal = $state(false);
  let minPlaying = $state(false);
  let charStream: CharStream | null = $state(null);
  let charIndex = $state(0);
  let orbPos = $state({ x: 0, y: 0 });
  let orbPlaced = $state(false);
  let orbMenuOpen = $state(false);
  let minLineEl: HTMLDivElement | null = $state(null);
  let minLineW = $state(0);
  let minCharW = $state(0);
  let stripStepMs = $state(200);

  // v4.2 §1：简约模式朗读跟读——TTS 继续播放，焦点与传送带同步。
  // 最小循环代际：切段/暂停时旧循环立即失效。
  let minTtsToken = 0;
  let minStepTimer: ReturnType<typeof setInterval> | null = null;
  let minSegStartIdx = 0;
  let minSegCum: number[] = [];
  let minSegStartMs = 0;
  let minSegAudioMs = -1;
  let minSegAudioAt = 0;

  // v4.2 §3：睡眠定时（分钟档 + 读完本章停）。
  type SleepChoice =
    | { kind: "minutes"; minutes: number; endsAt: number }
    | { kind: "chapter" };
  let sleepTimer = $state<SleepChoice | null>(null);
  let sleepLeftSecs = $state(0);
  let sleepTickTimer: ReturnType<typeof setInterval> | null = null;
  let timerPopOpen = $state(false);

  // v4.2 §4：夜间护眼模式（字体面板里开关；手动优先于自动）。
  let night = $state(false);
  let nightAuto = $state(false);

  // 播放循环代际：暂停/切行时旧循环立即失效。
  let playToken = 0;
  let charTimer: ReturnType<typeof setTimeout> | null = null;

  // v3 §1：内置开源音源（Kokoro 英文 + Piper 中文/英文备选 + 系统兜底）
  const voice = new VoiceTts();
  voice.onLoadProgress = (p) => {
    ttsLoad = p;
  };
  voice.onEngineChange = (v) => {
    ttsFallback = v;
  };
  // v4 §2：音频诊断行（引擎 / 模型 / 音频上下文 / 最近错误）。
  let ttsDiag = $state<TtsDiagnostics | null>(null);
  voice.onDiagnostics = (d) => {
    ttsDiag = d;
  };
  let trialBusy = $state<string | null>(null);

  let viewportEl: HTMLDivElement | null = $state(null);
  let resizeTimer: ReturnType<typeof setTimeout> | null = null;

  const totalLines = $derived(lines.length);
  const progressPct = $derived(
    totalLines > 0 ? Math.round(((index + 1) / totalLines) * 100) : 0,
  );
  const focusLine = $derived(lines[index]);
  const currentPara = $derived(lines[index]?.paraIndex ?? 0);
  const visible = $derived.by(() => {
    const out: { line: ReaderLine; offset: number }[] = [];
    for (let off = -2; off <= 2; off++) {
      const i = index + off;
      if (i >= 0 && i < lines.length) out.push({ line: lines[i], offset: off });
    }
    return out;
  });

  // 当前行切成的焦点单元（中文单字 / 英文单词）。
  const focusUnits = $derived(focusLine ? splitFocusUnits(focusLine.text) : []);
  const focusUnitClamped = $derived(
    focusUnits.length > 0 ? Math.min(focusUnit, focusUnits.length - 1) : 0,
  );

  // 当前章节（level ≤ 2 的最近一章）与章内段号。
  const chapters2 = $derived(
    ((doc as FlowDocument | null)?.chapters ?? []).filter((c) => c.level <= 2),
  );
  const currentChapter = $derived.by(() => {
    let cur: (typeof chapters2)[number] | null = null;
    for (const c of chapters2) {
      if (c.start_para <= currentPara) cur = c;
      else break;
    }
    return cur;
  });
  const chapterParaPos = $derived(
    currentChapter
      ? {
          pos: currentPara - currentChapter.start_para + 1,
          total: currentChapter.end_para - currentChapter.start_para + 1,
        }
      : { pos: 0, total: 0 },
  );

  // 回顾节点（未删除的），按章节分组。
  const visibleNodes = $derived.by(() => {
    const nodes = ((doc as FlowDocument | null)?.nodes ?? []).filter(
      (n) => !nodeDeleted.includes(n.id),
    );
    const groups: { chapter: string; items: ReviewNode[] }[] = [];
    for (const n of nodes) {
      const g = groups.find((x) => x.chapter === n.chapter);
      if (g) g.items.push(n);
      else groups.push({ chapter: n.chapter, items: [n] });
    }
    return groups;
  });
  const nodeCount = $derived(
    ((doc as FlowDocument | null)?.nodes ?? []).filter(
      (n) => !nodeDeleted.includes(n.id),
    ).length,
  );

  // 已删除的节点（软删除，可恢复）。
  const deletedNodes = $derived(
    ((doc as FlowDocument | null)?.nodes ?? []).filter((n) =>
      nodeDeleted.includes(n.id),
    ),
  );

  // 睡眠定时剩余显示（v4.2 §3）。
  const sleepLeftText = $derived.by(() => {
    if (!sleepTimer) return "";
    if (sleepTimer.kind === "chapter") return "读完本章停";
    const s = sleepLeftSecs;
    if (s >= 60) return `剩余 ${Math.ceil(s / 60)} 分钟`;
    return `剩余 00:${String(s).padStart(2, "0")}`;
  });

  // 简约模式：单行传送带的字符窗口（焦点前后各一段，避免整章几万个 span）。
  const minFontSize = $derived(fontSize + (orientation === "landscape" ? 10 : 4));

  // 简约模式当前段位（悬浮球菜单里显示）：第 X/Y 段。
  const minParaPos = $derived.by(() => {
    if (!charStream) return { pos: 0, total: 0 };
    const para = charStream.paraOf[Math.min(charIndex, charStream.paraOf.length - 1)] ?? 0;
    const ch = currentChapter;
    if (!ch) return { pos: 0, total: 0 };
    return {
      pos: para - ch.start_para + 1,
      total: ch.end_para - ch.start_para + 1,
    };
  });
  const minWin = $derived.by(() => {
    if (!charStream) return { start: 0, chars: [] as string[] };
    const start = Math.max(0, charIndex - 80);
    const end = Math.min(charStream.text.length, charIndex + 160);
    return { start, chars: [...charStream.text.slice(start, end)] };
  });
  const stripX = $derived(
    Math.round(minLineW * 0.33) - (charIndex - minWin.start) * (minCharW || minFontSize),
  );

  function showToast(msg: string) {
    toastMsg = msg;
    toastKey++;
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(() => (toastMsg = ""), 1500);
  }

  // ---------- 切行（按实测宽度；字体/字号/方向变化时重切，保持当前段落位置） ----------
  function rewrap() {
    if (!doc || !viewportEl) return;
    const keep = lines[index];
    const width = Math.max(200, viewportEl.clientWidth - 8);
    const measure = createMeasurer(fontSize, FONT_CSS[fontKey] ?? FONT_CSS.song);
    lines = wrapDocument(doc, measure, width);
    if (keep) {
      const ni = lines.findIndex(
        (l) => l.paraIndex === keep.paraIndex && l.lineInPara >= keep.lineInPara,
      );
      index = ni >= 0 ? ni : Math.min(index, lines.length - 1);
    }
    if (index < 0) index = 0;
  }

  function updateOrientation() {
    orientation = window.innerWidth / window.innerHeight > 1.1 ? "landscape" : "portrait";
  }

  function measureMinimal() {
    if (!minLineEl) return;
    minLineW = minLineEl.clientWidth;
    try {
      const measure = createMeasurer(minFontSize, FONT_CSS[fontKey] ?? FONT_CSS.song);
      const sample = "意识是人脑的机能和属性，世界是物质的。";
      minCharW = measure(sample) / [...sample].length;
    } catch {
      minCharW = minFontSize;
    }
  }

  function onResize() {
    updateOrientation();
    if (resizeTimer) clearTimeout(resizeTimer);
    resizeTimer = setTimeout(() => {
      rewrap();
      measureMinimal();
    }, 200);
  }

  // ---------- 播放控制（v3：异步循环，行推进由音频播完/节拍器驱动） ----------
  function sleep(ms: number) {
    return new Promise<void>((r) => setTimeout(r, ms));
  }

  // v4.2 §2：回顾节点用户态（改名/软删除）——随进度保存。
  function nodeStateList(): NodeState[] {
    return ((doc as FlowDocument | null)?.nodes ?? []).map((n) => ({
      id: n.id,
      custom_name: nodeNames[n.id] ?? null,
      deleted: nodeDeleted.includes(n.id),
    }));
  }

  async function saveProgress() {
    try {
      await invoke("save_progress", {
        progress: {
          book_id: bookId,
          line_index: index,
          speed,
          ambience: amb.getState(),
          nodes: nodeStateList(),
          updated_at: Math.floor(Date.now() / 1000),
        },
      });
    } catch {
      /* 网页预览模式下后端不可用，忽略 */
    }
  }

  /** 非朗读模式：焦点按单元节拍滑动，播完本行停留时间后返回。
   * 单步推进器同步（v4 §3）：每次只走一个单元。 */
  async function runUnitTicker(units: string[], totalMs: number, token: number) {
    const delays = units.map((u) => unitDelayMs(u, DEFAULT_WPM, speed));
    const sum = delays.reduce((a, b) => a + b, 0) || 1;
    const scale = totalMs / sum;
    for (let i = 0; i < units.length; i++) {
      if (token !== playToken || !playing) return;
      focusStepper.reset(i);
      await sleep(Math.max(20, delays[i] * scale));
    }
  }

  async function playLoop(token: number) {
    while (token === playToken && playing) {
      const line = lines[index];
      if (!line) {
        setPlaying(false);
        return;
      }
      const units = splitFocusUnits(line.text);
      focusStepper.setTotal(units.length);
      focusStepper.reset(0);
      const lineSecs =
        lineDurationSecs(line.text, DEFAULT_WPM, speed) + (line.isHeading ? 0.5 : 0);
      if (ttsOn) {
        const res = await voice.speak(line.text, speed, {
          onTime: (elapsed, duration) => {
            if (token !== playToken || units.length === 0) return;
            // v4 §3：只把目标交给推进器，推进器逐个单步追上，绝不直接跳过去。
            focusStepper.setTarget(
              Math.min(
                units.length - 1,
                Math.floor((elapsed / Math.max(0.01, duration)) * units.length),
              ),
            );
          },
        });
        ttsFallback = voice.usingSystemFallback;
        if (token !== playToken || !playing) return;
        if (res.ok && res.engine !== "system") {
          await sleep(200);
        } else {
          // 系统语音兜底或朗读失败：用节拍器走完本行（焦点照常滑动）。
          await runUnitTicker(units, lineSecs * 1000, token);
        }
      } else {
        await runUnitTicker(units, lineSecs * 1000, token);
      }
      if (token !== playToken || !playing) return;
      const ni = nextReadable(lines, index + 1);
      if (ni < 0) {
        setPlaying(false);
        return;
      }
      index = ni;
      void saveProgress();
    }
  }

  function restartLoop() {
    // v4.2 §1：简约模式下普通循环不跑（简约有自己的 TTS 循环），避免双路出声。
    if (minimal) return;
    const token = ++playToken;
    if (playing) void playLoop(token);
  }

  function setPlaying(v: boolean) {
    playing = v;
    if (v) {
      // 恢复上次会话的氛围音（需用户手势，播放键点按正好满足）。
      if (amb.rememberedIds.length > 0 && amb.activeIds.length === 0) {
        void amb.startAll().then(() => {
          ambActive = Object.fromEntries(
            amb.activeIds.map((id) => [id, amb.volumeOf(id)]),
          );
        });
      }
      const ni = nextReadable(lines, index);
      if (ni < 0) {
        playing = false;
        return;
      }
      index = ni;
      restartLoop();
    } else {
      playToken++;
      focusStepper.stop();
      voice.stop();
      void saveProgress();
    }
  }

  function step(delta: number) {
    const target = delta > 0 ? nextReadable(lines, index + 1) : index - 1;
    if (target >= 0 && target < lines.length) {
      playToken++;
      voice.stop();
      index = target;
      focusStepper.reset(0);
      restartLoop();
      void saveProgress();
    }
  }

  function jumpToPara(paraIndex: number) {
    const li = lines.findIndex(
      (l) => l.paraIndex >= paraIndex && l.text.trim() !== "",
    );
    if (li >= 0) {
      playToken++;
      voice.stop();
      index = li;
      focusStepper.reset(0);
      restartLoop();
      void saveProgress();
    }
  }

  // ---------- 氛围音（v2 §1，v4 §1：真实录音为主） ----------
  async function toggleAmb(id: AmbienceId) {
    const label = AMBIENCE_DEFS.find((d) => d.id === id)?.label ?? id;
    if (amb.isActive(id)) {
      amb.stop(id);
      const next = { ...ambActive };
      delete next[id];
      ambActive = next;
      showToast(`${label}已关闭`);
    } else {
      const ok = await amb.toggle(id);
      if (ok) {
        ambActive = { ...ambActive, [id]: amb.volumeOf(id) };
        showToast(`${label}已打开`);
      } else {
        showToast(`${label}启动失败：录音加载不到，请检查网络后重试`);
      }
    }
    void saveProgress();
  }

  function setAmbVol(id: AmbienceId, v: number) {
    amb.setVolume(id, v);
    ambActive = { ...ambActive, [id]: v };
    void saveProgress();
  }

  function toggleMuteAll() {
    ambMuted = !ambMuted;
    amb.setMuted(ambMuted);
    showToast(ambMuted ? "氛围音已全部静音" : "氛围音已恢复");
    void saveProgress();
  }

  // ---------- 朗读开关、语言与音色偏好 ----------
  function toggleTts() {
    ttsOn = !ttsOn;
    voice.setEnabled(ttsOn);
    if (ttsOn && playing) restartLoop();
  }

  /** 试听指定音色（v4 §2）：点一下立即播放一句短样例，验证有没有声。 */
  async function trialVoice(id: string) {
    if (trialBusy) return;
    trialBusy = id;
    showToast("正在试听…");
    const res = await voice.trial(id);
    trialBusy = null;
    if (res.ok) {
      showToast(
        res.engine === "system"
          ? "试听出声（系统语音）"
          : `试听出声（${res.engine === "kokoro" ? "Kokoro" : "Piper"}）`,
      );
    } else {
      showToast(`试听失败：${res.reason ?? "未知原因"}，请看诊断行`);
    }
  }

  function setTtsLang(pref: "auto" | "zh" | "en") {
    ttsLangPref = pref;
    voice.langPref = pref;
    if (playing) restartLoop();
  }

  function setVoice(lang: TtsLang, id: string) {
    if (lang === "zh") {
      ttsVoiceZh = id;
      voice.voicePref.zh = id;
      try {
        localStorage.setItem(VOICE_ZH_KEY, id);
      } catch {
        /* 忽略 */
      }
    } else {
      ttsVoiceEn = id;
      voice.voicePref.en = id;
      try {
        localStorage.setItem(VOICE_EN_KEY, id);
      } catch {
        /* 忽略 */
      }
    }
    ttsFallback = false;
    if (playing) restartLoop();
  }

  // ---------- 回顾节点：改名 / 软删除 / 恢复 / 导出 / 导入（v4.2 §2） ----------
  function renameNode(id: string, name: string) {
    nodeNames = { ...nodeNames, [id]: name };
    void saveProgress();
  }

  function deleteNode(id: string) {
    if (!nodeDeleted.includes(id)) {
      nodeDeleted = [...nodeDeleted, id];
      void saveProgress();
      showToast("节点已删除，可在下方恢复");
    }
  }

  function restoreNode(id: string) {
    nodeDeleted = nodeDeleted.filter((x) => x !== id);
    void saveProgress();
    showToast("节点已恢复");
  }

  /** 导出节点为 JSON 文件（换设备导入用）。 */
  function exportNodes() {
    if (!doc) return;
    const payload = {
      app: "FlowReader",
      version: 1,
      book_id: bookId,
      title: bookTitle,
      exported_at: new Date().toISOString(),
      nodes: nodeStateList().map((s) => {
        const n = doc!.nodes.find((x) => x.id === s.id)!;
        return {
          ...s,
          chapter: n.chapter,
          title: n.title,
          summary: n.summary,
          para_index: n.para_index,
          kind: n.kind,
        };
      }),
    };
    const blob = new Blob([JSON.stringify(payload, null, 2)], {
      type: "application/json",
    });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `flowreader-nodes-${bookId}.json`;
    a.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    showToast("节点已导出为 JSON");
  }

  /** 导入节点 JSON：按 id 合并改名/删除态，不在本书中的跳过并告知。 */
  async function importNodesFile(file: File) {
    try {
      const data = JSON.parse(await file.text());
      const arr = Array.isArray(data?.nodes) ? data.nodes : null;
      if (!arr) {
        showToast("导入失败：文件格式不对");
        return;
      }
      let applied = 0;
      let skipped = 0;
      const names = { ...nodeNames };
      const deleted = [...nodeDeleted];
      for (const item of arr) {
        if (!item || typeof item.id !== "string") {
          skipped++;
          continue;
        }
        if (!doc?.nodes.some((n) => n.id === item.id)) {
          skipped++;
          continue;
        }
        if (typeof item.custom_name === "string" && item.custom_name.trim()) {
          names[item.id] = item.custom_name.trim();
        }
        if (item.deleted === true && !deleted.includes(item.id)) {
          deleted.push(item.id);
        }
        if (item.deleted === false) {
          const i = deleted.indexOf(item.id);
          if (i >= 0) deleted.splice(i, 1);
        }
        applied++;
      }
      nodeNames = names;
      nodeDeleted = deleted;
      void saveProgress();
      showToast(
        `已导入 ${applied} 个节点${skipped ? `，${skipped} 个不在本书中已跳过` : ""}`,
      );
    } catch {
      showToast("导入失败：文件解析出错");
    }
  }

  // ---------- 睡眠定时 + 锁屏控制（v4.2 §3） ----------
  function ensureSleepTick() {
    if (sleepTickTimer) return;
    sleepTickTimer = setInterval(() => {
      if (!sleepTimer) return;
      if (sleepTimer.kind === "minutes") {
        sleepLeftSecs = Math.max(0, Math.ceil((sleepTimer.endsAt - Date.now()) / 1000));
        if (sleepLeftSecs <= 0) fireSleepTimer();
      } else {
        // 读完本章停：当前段落超过本章末段（简约模式按字符流段落算）。
        const para = minimal
          ? (charStream?.paraOf[Math.min(charIndex, (charStream?.paraOf.length ?? 1) - 1)] ?? currentPara)
          : currentPara;
        if (currentChapter && para > currentChapter.end_para) fireSleepTimer();
      }
    }, 1000);
  }

  function startSleepTimer(minutes: number) {
    sleepTimer = { kind: "minutes", minutes, endsAt: Date.now() + minutes * 60000 };
    sleepLeftSecs = minutes * 60;
    timerPopOpen = false;
    ensureSleepTick();
    showToast(`已设置 ${minutes} 分钟后停止`);
  }

  function startChapterTimer() {
    sleepTimer = { kind: "chapter" };
    timerPopOpen = false;
    ensureSleepTick();
    showToast("读完本章后停止");
  }

  function cancelSleepTimer() {
    sleepTimer = null;
    sleepLeftSecs = 0;
    timerPopOpen = false;
    showToast("已取消定时");
  }

  /** 定时到点：朗读停、流动停、氛围音淡出停止，进度已保存。 */
  function fireSleepTimer() {
    if (!sleepTimer) return;
    sleepTimer = null;
    sleepLeftSecs = 0;
    if (minimal) setMinPlaying(false);
    else setPlaying(false);
    amb.fadeOutStop(1500);
    showToast("已定时停止，明天继续");
    void saveProgress();
  }

  // ---------- 夜间护眼模式（v4.2 §4） ----------
  function toggleNight() {
    night = setNightManual(!night);
    nightAuto = getNightAuto();
    showToast(night ? "夜间模式已开" : "夜间模式已关");
  }

  function toggleNightAuto() {
    nightAuto = !nightAuto;
    night = setNightAuto(nightAuto);
    showToast(
      nightAuto
        ? "已开启按时间自动切换（22:00–07:00）"
        : "已关闭自动切换",
    );
  }

  // ---------- 简约模式（v2 §4 + v3 §4：严格单行传送带，横竖屏都适配）
  //   v4.2 §1：进入简约不再暂停朗读，TTS 继续播放、焦点与传送带同步。 ----------
  function enterMinimal() {
    if (!doc) return;
    const ch = currentChapter;
    const from = ch ? ch.start_para : 0;
    const to = ch ? ch.end_para : doc.paragraphs.length - 1;
    charStream = buildCharStream(doc, from, to);
    // 定位到当前段落在字符流中的起点。
    let ci = 0;
    for (let i = 0; i < charStream.paraOf.length; i++) {
      if (charStream.paraOf[i] >= currentPara) {
        ci = i;
        break;
      }
      ci = i;
    }
    charIndex = ci;
    // 停掉普通循环，但保留播放态，改走简约 TTS 循环（不静默、不丢位置）。
    playToken++;
    voice.stop();
    focusStepper.stop();
    minimal = true;
    minPlaying = playing;
    orbMenuOpen = false;
    void tick().then(measureMinimal);
    if (minPlaying) startMinimalPlayback();
  }

  function clearCharTimer() {
    if (charTimer) {
      clearTimeout(charTimer);
      charTimer = null;
    }
  }

  function scheduleChar() {
    clearCharTimer();
    if (!minimal || !minPlaying || !charStream) return;
    const i = charIndex;
    if (i >= charStream.text.length - 1) {
      setMinPlaying(false);
      return;
    }
    let delay = charDelayMs(charStream.text[i], DEFAULT_WPM, speed);
    // 跨段落边界略作停顿。
    if (charStream.paraOf[i + 1] !== charStream.paraOf[i]) delay += 400;
    stripStepMs = delay;
    charTimer = setTimeout(() => {
      charIndex = Math.min(charIndex + 1, charStream!.text.length - 1);
      scheduleChar();
    }, delay);
  }

  /** 某段落在字符流中的 [start, end) 区间；段落为空或不在流中时 start 为 -1。 */
  function charParaRange(para: number): { start: number; end: number } {
    if (!charStream) return { start: -1, end: -1 };
    let start = -1;
    let end = -1;
    for (let i = 0; i < charStream.paraOf.length; i++) {
      if (charStream.paraOf[i] === para) {
        if (start < 0) start = i;
        end = i + 1;
      } else if (start >= 0) {
        break;
      }
    }
    return { start, end };
  }

  function stopMinStepper() {
    if (minStepTimer) {
      clearInterval(minStepTimer);
      minStepTimer = null;
    }
  }

  /**
   * 简约 TTS 的逐字推进：40ms 一步，charIndex 一次只向目标走一个字。
   * 目标由音频进度（onTime，有则优先）或墙钟估算得出，绝不跳字。
   */
  function startMinStepper() {
    stopMinStepper();
    minStepTimer = setInterval(() => {
      if (!charStream || !minPlaying) return;
      const now = performance.now();
      const elapsed =
        minSegAudioMs >= 0 && now - minSegAudioAt < 800
          ? minSegAudioMs
          : now - minSegStartMs;
      let target = minSegStartIdx;
      while (
        target - minSegStartIdx < minSegCum.length &&
        minSegCum[target - minSegStartIdx] <= elapsed
      ) {
        target++;
      }
      target = Math.min(target, minSegStartIdx + Math.max(0, minSegCum.length - 1));
      if (charIndex < target) charIndex = Math.min(charIndex + 1, target);
    }, 40);
  }

  /** 简约模式朗读循环：逐段朗读，焦点与传送带同步；播完一段进下一段。 */
  async function minSpeakLoop(token: number) {
    while (minimal && minPlaying && token === minTtsToken && charStream) {
      const para = charStream.paraOf[Math.min(charIndex, charStream.paraOf.length - 1)] ?? 0;
      const range = charParaRange(para);
      if (range.start < 0) {
        charIndex = Math.min(charIndex + 1, charStream.text.length - 1);
        continue;
      }
      const startIdx = Math.max(charIndex, range.start);
      const text = charStream.text.slice(startIdx, range.end);
      if (!text.trim()) {
        charIndex = range.end;
        if (range.end >= charStream.text.length) break;
        continue;
      }
      // 本段逐字累计停留（供推进器按音频/墙钟进度换算目标位置）。
      minSegStartIdx = startIdx;
      minSegCum = [];
      let acc = 0;
      for (const ch of text) {
        acc += charDelayMs(ch, DEFAULT_WPM, speed);
        minSegCum.push(acc);
      }
      minSegStartMs = performance.now();
      minSegAudioMs = -1;
      startMinStepper();
      const res = await voice.speak(text, speed, {
        onTime: (elapsed) => {
          minSegAudioMs = elapsed * 1000;
          minSegAudioAt = performance.now();
        },
      });
      stopMinStepper();
      if (token !== minTtsToken || !minimal || !minPlaying) return;
      if (!res.ok) {
        // 朗读失败：用节拍器走完本段（焦点照常滑动），不静默快进。
        const totalMs = minSegCum.length ? minSegCum[minSegCum.length - 1] : 1000;
        minSegStartMs = performance.now();
        minSegAudioMs = -1;
        startMinStepper();
        await sleep(totalMs);
        stopMinStepper();
        if (token !== minTtsToken || !minimal || !minPlaying) return;
      }
      charIndex = range.end;
      if (range.end >= charStream.text.length) break;
    }
    if (minimal && minPlaying && token === minTtsToken) {
      setMinPlaying(false);
      showToast("本章读完");
    }
  }

  /** 启动简约模式播放：朗读开走 TTS 循环，关走节拍器传送带。 */
  function startMinimalPlayback() {
    clearCharTimer();
    stopMinStepper();
    if (!minimal || !charStream) return;
    if (ttsOn) {
      const token = ++minTtsToken;
      void minSpeakLoop(token);
    } else {
      scheduleChar();
    }
  }

  function restartMinimalPlayback() {
    minTtsToken++;
    voice.stop();
    startMinimalPlayback();
  }

  function setMinPlaying(v: boolean) {
    minPlaying = v;
    clearCharTimer();
    stopMinStepper();
    if (!v) {
      minTtsToken++;
      voice.stop();
      return;
    }
    startMinimalPlayback();
  }

  /** 简约模式内跳段（锁屏上一段/下一段用）：落到目标段起点，播放中则重启循环。 */
  function minJumpPara(delta: number) {
    if (!charStream || !doc) return;
    const cur = charStream.paraOf[Math.min(charIndex, charStream.paraOf.length - 1)] ?? 0;
    const range = charParaRange(cur + delta);
    if (range.start < 0) return;
    charIndex = range.start;
    if (minPlaying) restartMinimalPlayback();
  }

  /** 简约模式内朗读开关：切开关后重启本模式的播放循环。 */
  function toggleTtsMinimal() {
    toggleTts();
    if (minimal && minPlaying) restartMinimalPlayback();
  }

  function exitMinimal() {
    clearCharTimer();
    stopMinStepper();
    const resume = minPlaying;
    minPlaying = false;
    minTtsToken++;
    voice.stop();
    minimal = false;
    orbMenuOpen = false;
    // 回到普通视图：按简约末位置对齐段落，播放态与进简约前一致。
    playing = resume;
    if (charStream) {
      const para = charStream.paraOf[Math.min(charIndex, charStream.paraOf.length - 1)] ?? currentPara;
      jumpToPara(para);
    } else if (!resume) {
      setPlaying(false);
    }
  }

  // ---------- 通用拖动：返回 pointerdown 处理函数，区分点按与拖动 ----------
  function dragHandler(
    move: (dx: number, dy: number) => void,
    end: (moved: boolean) => void,
  ) {
    return (e: PointerEvent) => {
      const startX = e.clientX;
      const startY = e.clientY;
      let moved = false;
      const el = e.currentTarget as HTMLElement;
      el.setPointerCapture(e.pointerId);
      const onMove = (ev: PointerEvent) => {
        const dx = ev.clientX - startX;
        const dy = ev.clientY - startY;
        if (Math.abs(dx) > 6 || Math.abs(dy) > 6) moved = true;
        if (moved) move(dx, dy);
      };
      const onUp = () => {
        el.removeEventListener("pointermove", onMove);
        el.removeEventListener("pointerup", onUp);
        el.removeEventListener("pointercancel", onUp);
        end(moved);
      };
      el.addEventListener("pointermove", onMove);
      el.addEventListener("pointerup", onUp);
      el.addEventListener("pointercancel", onUp);
    };
  }

  // 悬浮球拖动。
  let orbStart = { x: 0, y: 0, left: 0, top: 0 };
  function onOrbPointerDown(e: PointerEvent) {
    orbStart = { x: e.clientX, y: e.clientY, left: orbPos.x, top: orbPos.y };
    dragHandler(
      (dx, dy) => {
        orbPos = {
          x: Math.min(Math.max(0, orbStart.left + dx), window.innerWidth - 48),
          y: Math.min(Math.max(0, orbStart.top + dy), window.innerHeight - 48),
        };
      },
      (moved) => {
        if (!moved) orbMenuOpen = !orbMenuOpen;
      },
    )(e);
  }

  // 简约传送带：点按暂停/继续，横滑快进。
  let seekStart = { x: 0, index: 0 };
  function onTickerPointerDown(e: PointerEvent) {
    seekStart = { x: e.clientX, index: charIndex };
    dragHandler(
      (dx) => {
        if (!charStream) return;
        charIndex = Math.min(
          Math.max(0, seekStart.index + Math.round(dx / 6)),
          charStream.text.length - 1,
        );
      },
      (moved) => {
        if (!moved) setMinPlaying(!minPlaying);
        else if (minPlaying) restartMinimalPlayback();
      },
    )(e);
  }

  // v3 §3：点屏幕其他区域 → 底部栏自动归位为收起态（只留一行最小控制条）。
  // 选完设置不立即收起；只有“点其他区域”才触发。
  function onPageTap(e: MouseEvent) {
    const t = e.target as HTMLElement;
    if (
      t.closest(
        ".controls, .dock, .drawer, .font-pop, .timer-pop, .orb-menu, .topbar, .toast, .backdrop",
      )
    ) {
      return;
    }
    dockOpen = false;
    fontPanelOpen = false;
    timerPopOpen = false;
  }

  // v4.2 §3：锁屏控制（MediaSession）——书名 + 章节名，播放/暂停/上一段/下一段，
  // 与应用内状态双向同步；戴耳机线控同样可用。
  function setupMediaSession() {
    if (typeof navigator === "undefined" || !("mediaSession" in navigator)) return;
    try {
      const ms = navigator.mediaSession;
      ms.setActionHandler("play", () => {
        if (minimal) setMinPlaying(true);
        else setPlaying(true);
      });
      ms.setActionHandler("pause", () => {
        if (minimal) setMinPlaying(false);
        else setPlaying(false);
      });
      ms.setActionHandler("previoustrack", () => {
        if (minimal) minJumpPara(-1);
        else step(-1);
      });
      ms.setActionHandler("nexttrack", () => {
        if (minimal) minJumpPara(1);
        else step(1);
      });
    } catch {
      /* 不支持则忽略 */
    }
  }

  // 锁屏元数据随章节与播放态同步。
  $effect(() => {
    if (typeof navigator === "undefined" || !("mediaSession" in navigator)) return;
    if (!bookTitle) return;
    try {
      navigator.mediaSession.metadata = new MediaMetadata({
        title: bookTitle,
        artist: currentChapter?.title ?? "FlowReader",
        album: "FlowReader",
      });
      navigator.mediaSession.playbackState =
        playing || minPlaying ? "playing" : "paused";
    } catch {
      /* 忽略 */
    }
  });

  // ---------- 加载 ----------
  onMount(async () => {
    bookId = $page.url.searchParams.get("book") ?? "politics-2027";
    // v4.2 §4：夜间模式偏好（手动优先，自动按时间）。
    night = resolveNight();
    nightAuto = getNightAuto();
    applyNightTheme();
    setupMediaSession();
    updateOrientation();
    window.addEventListener("resize", onResize);
    try {
      const savedFont = localStorage.getItem(FONT_PREF_KEY);
      if (savedFont && FONT_CSS[savedFont]) fontKey = savedFont;
      const savedZh = localStorage.getItem(VOICE_ZH_KEY);
      if (savedZh && (VOICE_OPTIONS.some((v) => v.id === savedZh) || savedZh === "system")) {
        ttsVoiceZh = savedZh;
        voice.voicePref.zh = savedZh;
      }
      const savedEn = localStorage.getItem(VOICE_EN_KEY);
      if (savedEn && (VOICE_OPTIONS.some((v) => v.id === savedEn) || savedEn === "system")) {
        ttsVoiceEn = savedEn;
        voice.voicePref.en = savedEn;
      }
    } catch {
      /* 忽略 */
    }
    try {
      const [loadedDoc, saved] = await Promise.all([
        invoke<FlowDocument>("load_document", { source: bookId }),
        invoke<{
          line_index: number;
          speed: number;
          ambience?: { sounds: { id: string; vol: number }[]; muted: boolean };
          nodes?: { id: string; custom_name?: string | null; deleted: boolean }[] | null;
        } | null>("load_progress", {
          bookId,
        }).catch(() => null),
      ]);
      doc = loadedDoc;
      bookTitle = loadedDoc.title;
      currentDoc.set(loadedDoc);
      if (saved) {
        index = Math.min(saved.line_index, 100000);
        speed = saved.speed || 1.2;
        if (saved.ambience) {
          amb.restore(saved.ambience);
          ambMuted = !!saved.ambience.muted;
          amb.setMuted(ambMuted);
          ambActive = Object.fromEntries(
            amb.rememberedIds.map((id) => [id, amb.volumeOf(id)]),
          );
        }
        // v4.2 §2：恢复回顾节点用户态（改名/软删除）。
        if (saved.nodes) {
          const names: Record<string, string> = {};
          const deleted: string[] = [];
          for (const s of saved.nodes) {
            if (s.custom_name) names[s.id] = s.custom_name;
            if (s.deleted) deleted.push(s.id);
          }
          nodeNames = names;
          nodeDeleted = deleted;
        }
      }
      rewrap();
      if (saved) {
        // 进度按段落对齐到重切后的行
        const keep = lines[Math.min(index, lines.length - 1)];
        if (keep) index = Math.max(0, lines.findIndex((l) => l.paraIndex === keep.paraIndex));
      }
      loading = false;
    } catch (e) {
      error = `文档加载失败：${e instanceof Error ? e.message : String(e)}`;
      loading = false;
    }
    // 悬浮球默认位置（右下角）。
    orbPos = { x: Math.max(8, window.innerWidth - 56), y: Math.max(8, window.innerHeight - 180) };
    orbPlaced = true;
  });

  onDestroy(() => {
    playToken++;
    focusStepper.dispose();
    voice.stop();
    clearCharTimer();
    stopMinStepper();
    minTtsToken++;
    if (sleepTickTimer) clearInterval(sleepTickTimer);
    amb.stopAll();
    window.removeEventListener("resize", onResize);
    void saveProgress();
  });
</script>

<!-- svelte-ignore a11y_no_noninteractive_element_interactions -- 底部栏“点其他区域自动归位”需要容器级点按监听 -->
<main
  class="reader-page"
  onclick={onPageTap}
  onkeydown={(e) => {
    if (e.key === "Escape") {
      dockOpen = false;
      fontPanelOpen = false;
      drawerOpen = false;
    }
  }}
>
  {#if toastMsg}
    {#key toastKey}
      <div class="toast">{toastMsg}</div>
    {/key}
  {/if}

  {#if minimal && charStream}
    <!-- 简约模式：严格单行传送带 + 边缘悬浮球 -->
    <div class="minimal-view {orientation}">
      <div
        class="min-line"
        bind:this={minLineEl}
        style="--read-size: {minFontSize}px; --read-font: {FONT_CSS[fontKey]}"
        onpointerdown={onTickerPointerDown}
        role="button"
        tabindex="0"
        aria-label="简约阅读：点按暂停或继续，横滑快进"
      >
        <div
          class="min-strip"
          style="transform: translateX({stripX}px); transition: transform {stripStepMs}ms linear;"
        >
          {#each minWin.chars as ch, k}
            {@const rel = minWin.start + k}
            <span
              class:tk-focus={rel === charIndex}
              class:tk-before={rel < charIndex}
            >{ch}</span>
          {/each}
        </div>
      </div>
      <p class="min-hint muted">{minPlaying ? "流动中 · 点按暂停 · 横滑快进" : "已暂停 · 点按继续"}</p>
    </div>
    {#if orbPlaced}
      <button
        class="orb"
        style="left: {orbPos.x}px; top: {orbPos.y}px;"
        onpointerdown={onOrbPointerDown}
        aria-label="简约模式菜单"
      >
        <Icon name="orb" size={20} />
      </button>
      {#if orbMenuOpen}
        <div
          class="orb-menu"
          style="left: {Math.min(orbPos.x, window.innerWidth - 180)}px; top: {Math.max(8, orbPos.y - 150)}px;"
        >
          <button class="capsule" onclick={() => setMinPlaying(!minPlaying)}>
            {minPlaying ? "暂停" : "继续"}
          </button>
          <button class="capsule" class:on={ttsOn} onclick={toggleTtsMinimal}>
            <Icon name="tts" size={15} /> 朗读 {ttsOn ? "· 开" : "· 关"}
          </button>
          <p class="orb-seg">第 {minParaPos.pos} / {minParaPos.total} 段</p>
          {#if sleepTimer}
            <p class="orb-seg">{sleepLeftText}</p>
          {/if}
          <div class="orb-speed">
            <button class="capsule" onclick={() => (speed = Math.max(0.5, +(speed - 0.1).toFixed(1)))} aria-label="减速">
              <Icon name="minus" size={14} />
            </button>
            <span>{speed.toFixed(1)}×</span>
            <button class="capsule" onclick={() => (speed = Math.min(3, +(speed + 0.1).toFixed(1)))} aria-label="加速">
              <Icon name="plus" size={14} />
            </button>
          </div>
          <button class="capsule" onclick={exitMinimal}>退出简约</button>
        </div>
      {/if}
    {/if}
  {:else}
    <header class="topbar">
      <button class="back" onclick={() => goto("/")}><Icon name="chevron-left" size={16} /> 书架</button>
      <div class="title">{bookTitle || "FlowReader"}</div>
      <div class="top-actions">
        <button class="capsule sm" onclick={() => (drawerOpen = true)}><Icon name="book" size={15} /> 目录</button>
        <button class="capsule sm" onclick={enterMinimal}><Icon name="minimal" size={15} /> 简约</button>
      </div>
    </header>

    {#if loading}
      <div class="bento status">正在加载文档…</div>
    {:else if error}
      <div class="bento status">
        <p>{error}</p>
        <button class="primary" onclick={() => location.reload()}>重试</button>
      </div>
    {:else}
      {#if ttsLoad}
        <div class="load-bar">
          <p>{ttsLoad.label}{ttsLoad.pct !== null ? ` · ${ttsLoad.pct}%` : ""}</p>
          <div class="bar"><span style="width: {ttsLoad.pct ?? 8}%"></span></div>
        </div>
      {/if}
      {#if ttsOn}
        <!-- v4 §2：音频诊断行——引擎 / 模型 / 音频上下文 / 最近错误，常驻 -->
        <div class="diag">
          <p>
            朗读 · 引擎：{ttsDiag?.engine ?? "未开始"} ｜ 模型：{ttsDiag?.modelState ?? "未下载"} ｜ 音频：{ttsDiag?.audioState ?? "未创建"}
          </p>
          {#if ttsDiag?.lastError}
            <p class="diag-err">{ttsDiag.lastError}</p>
          {/if}
          <p class="muted">请确认手机媒体音量已打开、未静音。点音色旁的“试听”可立即验证有没有声。</p>
        </div>
      {/if}

      <!-- 流动阅读区：焦点行居中偏上，上下各两行渐隐；焦点逐字滑动 -->
      <div
        class="viewport {orientation}"
        bind:this={viewportEl}
        style="--read-size: {fontSize}px; --read-font: {FONT_CSS[fontKey]}"
      >
        {#each visible as { line, offset }}
          {#if offset === 0}
            <p class="flow-line focus" class:heading={line.isHeading}>
              {#each focusUnits as u, i}
                <span
                  class:u-read={i < focusUnitClamped}
                  class:u-focus={i === focusUnitClamped}
                >{u}</span>
              {/each}
            </p>
          {:else}
            <p class="flow-line dim" class:heading={line.isHeading}>{line.text}</p>
          {/if}
        {/each}
        {#if !focusLine}
          <p class="muted">已读完本章内容。</p>
        {/if}
        <!-- v3 §2：焦点行附近的极小字号段位标注（替代右下角专注浮块） -->
        <div class="focus-meta">
          <Icon name="focus" size={13} />
          <span>第 {chapterParaPos.pos} / {chapterParaPos.total} 段</span>
          <span class="focus-bar"><span style="width: {progressPct}%"></span></span>
          <span>{progressPct}%</span>
        </div>
      </div>

      <div class="progress muted">
        <button class="step" onclick={() => step(-1)} aria-label="上一行"><Icon name="chevron-left" size={18} /></button>
        {#if currentChapter}
          {currentChapter.title} · 第 {index + 1} / {totalLines} 行 · {progressPct}%
        {:else}
          第 {index + 1} / {totalLines} 行 · {progressPct}%
        {/if}
        <button class="step" onclick={() => step(1)} aria-label="下一行"><Icon name="chevron-right" size={18} /></button>
      </div>

      <!-- 控制条：展开态为 Bento 卡片；点其他区域后归位为一行最小控制条 -->
      {#if dockOpen}
        <section class="bento controls dock-anim">
          <div class="row play-row">
            <button
              class="play-main"
              onclick={() => setPlaying(!playing)}
              aria-label={playing ? "暂停" : "开始浮现"}
            >
              {#if playing}<Icon name="pause" size={20} />{:else}<Icon name="play" size={20} />{/if}
            </button>
            <label class="ctl grow">
              倍速 {speed.toFixed(1)}× · 约 {wpmAtSpeed(DEFAULT_WPM, speed)} 字/分钟
              <Slider
                bind:value={speed}
                min={0.5}
                max={3}
                step={0.1}
                format={(v) => `${v.toFixed(1)}×`}
                label="倍速"
                onchange={() => {
                  if (playing) restartLoop();
                  void saveProgress();
                }}
              />
            </label>
          </div>

          <div class="amb-block">
            <div class="chips" role="group" aria-label="氛围音">
              {#each AMBIENCE_DEFS as d}
                <button
                  class="chip"
                  class:on={amb.isActive(d.id)}
                  onclick={() => toggleAmb(d.id)}
                  title={d.hint}
                >
                  <Icon name={AMB_ICON[d.id]} size={15} />{d.label}
                </button>
              {/each}
              <button class="chip" onclick={toggleMuteAll}>
                <Icon name="mute" size={15} />{ambMuted ? "取消静音" : "全部静音"}
              </button>
            </div>
            <p class="amb-note muted">14 首全部为真实录音 · CC0 / 公共领域</p>
            {#if Object.keys(ambActive).length > 0}
              <div class="vol-rows">
                {#each Object.entries(ambActive) as [id, vol]}
                  <label class="vol-row">
                    {AMBIENCE_DEFS.find((d) => d.id === id)?.label ?? id}
                    <Slider
                      value={vol}
                      min={0}
                      max={0.5}
                      step={0.05}
                      format={(v) => `${Math.round((v / 0.5) * 100)}%`}
                      label="{AMBIENCE_DEFS.find((d) => d.id === id)?.label ?? id}音量"
                      oninput={(v) => setAmbVol(id as AmbienceId, v)}
                    />
                  </label>
                {/each}
              </div>
            {/if}
          </div>

          <div class="row">
            <button
              class="capsule"
              class:on={ttsOn}
              onclick={toggleTts}
            >
              <Icon name="tts" size={16} /> 朗读 {ttsOn ? "· 开" : "· 关"}
            </button>
            <div class="timer-cell">
              <button
                class="capsule"
                class:on={sleepTimer !== null}
                onclick={() => (timerPopOpen = !timerPopOpen)}
              >
                <Icon name="timer" size={16} /> 定时{sleepTimer ? ` · ${sleepLeftText}` : ""}
              </button>
              {#if timerPopOpen}
                <div class="timer-pop">
                  <p class="sec-title">睡眠定时</p>
                  {#each [15, 30, 45, 60] as m}
                    <button class="timer-opt" onclick={() => startSleepTimer(m)}>
                      {m} 分钟后停止
                    </button>
                  {/each}
                  <button class="timer-opt" onclick={startChapterTimer}>读完本章停</button>
                  {#if sleepTimer}
                    <button class="timer-opt danger" onclick={cancelSleepTimer}>取消定时</button>
                  {/if}
                </div>
              {/if}
            </div>
            <div class="font-cell">
              <button class="capsule" onclick={() => (fontPanelOpen = !fontPanelOpen)}>
                <Icon name="font" size={16} /> 字体 · {FONT_LABEL[fontKey] ?? "宋体"}
              </button>
              {#if fontPanelOpen}
                <div
                  class="backdrop"
                  onclick={() => (fontPanelOpen = false)}
                  aria-hidden="true"
                ></div>
                <div class="font-pop">
                  <div class="font-grid">
                    {#each FONTS as f}
                      <button
                        class="capsule"
                        class:on={fontKey === f.key}
                        onclick={() => {
                          fontKey = f.key;
                          try {
                            localStorage.setItem(FONT_PREF_KEY, f.key);
                          } catch {
                            /* 忽略 */
                          }
                          rewrap();
                          fontPanelOpen = false;
                        }}
                      >
                        {f.label}
                      </button>
                    {/each}
                  </div>
                  <label class="ctl">
                    字号 {fontSize}px
                    <Slider
                      bind:value={fontSize}
                      min={18}
                      max={30}
                      step={1}
                      format={(v) => `${v}px`}
                      label="字号"
                      onchange={rewrap}
                    />
                  </label>
                  <div class="lang-row">
                    <span class="muted">朗读语言</span>
                    {#each [["auto", "自动"], ["zh", "中文"], ["en", "英文"]] as [key, label]}
                      <button
                        class="capsule sm"
                        class:on={ttsLangPref === key}
                        onclick={() => setTtsLang(key as "auto" | "zh" | "en")}
                      >
                        {label}
                      </button>
                    {/each}
                  </div>
                  <div class="voice-sec">
                    <p class="sec-title">朗读音色（内置开源）</p>
                    <div class="lang-row">
                      <span class="muted">中文</span>
                      {#each VOICE_OPTIONS.filter((v) => v.lang === "zh") as v}
                        <span class="voice-pick">
                          <button
                            class="capsule sm"
                            class:on={ttsVoiceZh === v.id}
                            onclick={() => setVoice("zh", v.id)}
                          >
                            {v.label}
                          </button>
                          <button
                            class="capsule sm ghost"
                            disabled={trialBusy === v.id}
                            onclick={() => trialVoice(v.id)}
                          >
                            {trialBusy === v.id ? "试听中…" : "试听"}
                          </button>
                        </span>
                      {/each}
                      <button
                        class="capsule sm"
                        class:on={ttsVoiceZh === "system"}
                        onclick={() => setVoice("zh", "system")}
                      >
                        系统语音
                      </button>
                    </div>
                    <div class="lang-row">
                      <span class="muted">英文</span>
                      {#each VOICE_OPTIONS.filter((v) => v.lang === "en") as v}
                        <span class="voice-pick">
                          <button
                            class="capsule sm"
                            class:on={ttsVoiceEn === v.id}
                            onclick={() => setVoice("en", v.id)}
                          >
                            {v.label}
                          </button>
                          <button
                            class="capsule sm ghost"
                            disabled={trialBusy === v.id}
                            onclick={() => trialVoice(v.id)}
                          >
                            {trialBusy === v.id ? "试听中…" : "试听"}
                          </button>
                        </span>
                      {/each}
                      <button
                        class="capsule sm"
                        class:on={ttsVoiceEn === "system"}
                        onclick={() => setVoice("en", "system")}
                      >
                        系统语音
                      </button>
                    </div>
                    <p class="about-note">
                      音源：英文 Kokoro-82M（Apache 2.0）· 中文 Piper 华妍 / 英文 Lessac（MIT）。
                      首次下载后离线可用；普通话音质弱于英语。
                    </p>
                  </div>
                  <div class="voice-sec">
                    <p class="sec-title">夜读护眼</p>
                    <div class="lang-row">
                      <button class="capsule sm" class:on={night} onclick={toggleNight}>
                        <Icon name="night" size={14} /> {night ? "夜间模式 · 开" : "夜间模式 · 关"}
                      </button>
                      <button class="capsule sm" class:on={nightAuto} onclick={toggleNightAuto}>
                        自动切换（22:00–07:00）
                      </button>
                    </div>
                    <p class="about-note">暖色纸感背景，晚上背书不刺眼；手动开关优先于自动。</p>
                  </div>
                </div>
              {/if}
            </div>
          </div>
        </section>
      {:else}
        <!-- 收起态：只留一行最小控制条 -->
        <section class="bento dock dock-anim">
          <button
            class="play-mini"
            onclick={() => setPlaying(!playing)}
            aria-label={playing ? "暂停" : "开始浮现"}
          >
            {#if playing}<Icon name="pause" size={17} />{:else}<Icon name="play" size={17} />{/if}
          </button>
          <span class="dock-speed">{speed.toFixed(1)}× · {progressPct}%{#if sleepTimer} · {sleepLeftText}{/if}</span>
          <button
            class="capsule sm"
            class:on={ttsOn}
            onclick={toggleTts}
            aria-label="朗读开关"
          >
            <Icon name="tts" size={15} />
          </button>
          <button
            class="dock-expand"
            onclick={() => (dockOpen = true)}
            aria-label="展开控制条"
          >
            <Icon name="chevron-up" size={18} />
          </button>
        </section>
      {/if}
    {/if}

    <!-- 目录 / 回顾抽屉 -->
    {#if drawerOpen}
      <div class="backdrop" onclick={() => (drawerOpen = false)} aria-hidden="true"></div>
      <aside class="drawer">
        <div class="drawer-head">
          <div class="tabs">
            <button class:active={drawerTab === "chapters"} onclick={() => (drawerTab = "chapters")}>
              章节
            </button>
            <button class:active={drawerTab === "nodes"} onclick={() => (drawerTab = "nodes")}>
              回顾节点（{nodeCount}）
            </button>
          </div>
          <button class="capsule sm" onclick={() => (drawerOpen = false)}><Icon name="x" size={14} /> 关闭</button>
        </div>
        {#if drawerTab === "chapters"}
          <ul class="chapter-list">
            {#each chapters2 as c}
              <li>
                <button
                  class="chapter-item"
                  class:current={currentChapter?.title === c.title}
                  class:lv1={c.level === 1}
                  onclick={() => {
                    jumpToPara(c.start_para);
                    drawerOpen = false;
                  }}
                >
                  <span class="chapter-title">{c.title}</span>
                  <span class="muted">{c.end_para - c.start_para + 1} 段</span>
                </button>
              </li>
            {/each}
            {#if chapters2.length === 0}
              <li class="muted">未检测到章节结构。</li>
            {/if}
          </ul>
        {:else}
          <div class="node-tools">
            <button class="capsule sm" onclick={exportNodes}>
              <Icon name="download" size={14} /> 导出节点
            </button>
            <button class="capsule sm" onclick={() => nodeFileInput?.click()}>
              <Icon name="upload" size={14} /> 导入节点
            </button>
            <input
              type="file"
              accept="application/json,.json"
              hidden
              bind:this={nodeFileInput}
              onchange={(e) => {
                const f = e.currentTarget.files?.[0];
                if (f) void importNodesFile(f);
                e.currentTarget.value = "";
              }}
            />
          </div>
          <p class="about-note">改名、删除随进度保存；导出 JSON 可到另一台设备导入。云同步后续版本再做。</p>
          <div class="node-list">
            {#each visibleNodes as g}
              <p class="node-group">{g.chapter}</p>
              {#each g.items as n}
                <div class="node-item">
                  <button
                    class="node-main"
                    onclick={() => {
                      jumpToPara(n.para_index);
                      drawerOpen = false;
                    }}
                  >
                    <span class="node-kind"><Icon name={n.kind === "table" ? "table" : "image"} size={13} /></span>
                    <span class="node-text">
                      <span class="node-title">{nodeNames[n.id] ?? n.title}</span>
                      <span class="muted node-summary">{n.summary}</span>
                    </span>
                  </button>
                  <span class="node-ops">
                    {#if renamingNode === n.id}
                      <input
                        class="rename-input"
                        value={nodeNames[n.id] ?? n.title}
                        onchange={(e) => {
                          const v = e.currentTarget.value.trim();
                          if (v) renameNode(n.id, v);
                          renamingNode = null;
                        }}
                        onkeydown={(e) => {
                          if (e.key === "Enter") (e.currentTarget as HTMLInputElement).blur();
                          if (e.key === "Escape") renamingNode = null;
                        }}
                        aria-label="重命名节点"
                      />
                    {:else}
                      <button
                        class="mini-op"
                        onclick={() => (renamingNode = n.id)}
                        aria-label="改名"
                      >
                        <Icon name="edit" size={14} />
                      </button>
                      <button
                        class="mini-op"
                        onclick={() => deleteNode(n.id)}
                        aria-label="删除节点"
                      >
                        <Icon name="x" size={14} />
                      </button>
                    {/if}
                  </span>
                </div>
              {/each}
            {/each}
            {#if visibleNodes.length === 0}
              <p class="muted">本章没有检测到图表。</p>
            {/if}
            {#if deletedNodes.length > 0}
              <p class="node-group">已删除（可恢复）</p>
              {#each deletedNodes as n}
                <div class="node-item deleted">
                  <span class="node-text">
                    <span class="node-title">{nodeNames[n.id] ?? n.title}</span>
                    <span class="muted node-summary">{n.summary}</span>
                  </span>
                  <button class="mini-op restore-op" onclick={() => restoreNode(n.id)} aria-label="恢复节点">
                    <Icon name="restore" size={14} /> 恢复
                  </button>
                </div>
              {/each}
            {/if}
          </div>
        {/if}
      </aside>
    {/if}
  {/if}
</main>

<style>
  .reader-page {
    max-width: 1080px;
    margin: 0 auto;
    padding: 20px 20px 32px;
    min-height: 100vh;
    display: flex;
    flex-direction: column;
  }

  .topbar {
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 12px;
    padding: 4px 4px 16px;
  }

  .title {
    font-weight: 700;
    font-size: 16px;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    flex: 1;
    text-align: center;
  }

  .top-actions {
    display: flex;
    gap: 6px;
  }

  .back {
    background: none;
    padding: 4px 8px;
    color: var(--text-2);
    display: inline-flex;
    align-items: center;
    gap: 2px;
  }

  .muted {
    color: var(--text-2);
    font-size: 13px;
  }

  .hint {
    background: var(--accent-soft);
    color: var(--accent-text);
    border-radius: var(--radius-md);
    padding: 10px 14px;
    font-size: 14px;
    margin: 0 0 12px;
  }

  /* v4 §2：音频诊断行——引擎 / 模型 / 音频上下文 / 最近错误，常驻 */
  .diag {
    background: var(--surface-1);
    border-radius: var(--radius-md);
    padding: 10px 14px;
    margin: 0 0 12px;
    font-size: 13px;
    color: var(--text-2);
    line-height: 1.7;
  }

  .diag p {
    margin: 0;
  }

  .diag-err {
    color: #c2410c;
  }

  /* 音色选择 + 试听按钮组 */
  .voice-pick {
    display: inline-flex;
    gap: 4px;
    align-items: center;
  }

  .capsule.ghost {
    background: none;
    border: 1px solid var(--surface-3);
    color: var(--text-2);
  }

  .amb-note {
    margin: 0;
  }

  /* 模型下载进度条 */
  .load-bar {
    background: var(--surface-1);
    border-radius: var(--radius-md);
    padding: 10px 14px;
    margin: 0 0 12px;
    font-size: 13px;
    color: var(--text-2);
  }

  .load-bar p {
    margin: 0 0 8px;
  }

  .load-bar .bar {
    height: 4px;
    background: var(--surface-3);
    border-radius: 2px;
    overflow: hidden;
  }

  .load-bar .bar span {
    display: block;
    height: 100%;
    background: var(--accent);
    transition: width 0.3s ease;
  }

  /* 顶部轻量 toast：不遮挡操作区，1.5 秒消失 */
  .toast {
    position: fixed;
    top: 12px;
    left: 50%;
    transform: translateX(-50%);
    background: #1a1a18;
    color: #fff;
    font-size: 13px;
    padding: 8px 16px;
    border-radius: 999px;
    z-index: 120;
    animation: toast-in 0.2s ease;
    white-space: nowrap;
    max-width: 90vw;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  @keyframes toast-in {
    from {
      opacity: 0;
      transform: translate(-50%, -6px);
    }
    to {
      opacity: 1;
      transform: translate(-50%, 0);
    }
  }

  /* 阅读区：焦点行固定在视觉中心偏上 */
  .viewport {
    flex: 1;
    min-height: 46vh;
    display: flex;
    flex-direction: column;
    justify-content: center;
    background: var(--surface-1);
    border-radius: var(--radius-lg);
    padding: 28px 24px;
    font-family: var(--read-font);
    font-size: var(--read-size);
    line-height: 1.9;
    width: 100%;
    max-width: 720px;
    align-self: center;
  }

  /* 横屏：行宽上限 640px，控制条贴底不断行 */
  @media (orientation: landscape) {
    .viewport {
      max-width: 640px;
      padding: 24px 40px;
      line-height: 2.1;
      min-height: 40vh;
    }
    .reader-page {
      padding-top: 12px;
    }
  }

  .flow-line {
    margin: 10px 0;
    transition: opacity 0.3s ease;
  }

  .flow-line.dim {
    opacity: 0.4;
  }

  .flow-line.focus {
    font-weight: 600;
    border-left: 3px solid var(--accent);
    padding-left: 12px;
    animation: rise 0.3s ease;
  }

  .flow-line.heading {
    font-size: 1.15em;
    font-weight: 700;
  }

  /* v3 §2：逐字焦点——当前字橙底，已读淡色 */
  .flow-line .u-read {
    opacity: 0.45;
  }

  .flow-line .u-focus {
    background: var(--accent);
    color: #fff;
    border-radius: 4px;
    padding: 0 2px;
    margin: 0 -2px;
  }

  /* v3 §2：焦点行附近的极小字号段位标注（替代右下角专注浮块） */
  .focus-meta {
    display: flex;
    align-items: center;
    gap: 6px;
    margin-top: 18px;
    font-size: 12px;
    color: var(--text-3);
    font-family: var(--font-ui, system-ui, sans-serif);
  }

  .focus-bar {
    flex: 1;
    height: 2px;
    background: var(--surface-3);
    border-radius: 1px;
    overflow: hidden;
  }

  .focus-bar span {
    display: block;
    height: 100%;
    background: var(--accent);
    transition: width 0.3s ease;
  }

  @keyframes rise {
    from {
      opacity: 0;
      transform: translateY(6px);
    }
    to {
      opacity: 1;
      transform: translateY(0);
    }
  }

  .progress {
    display: flex;
    align-items: center;
    justify-content: center;
    gap: 10px;
    padding: 12px 0 4px;
  }

  .step {
    background: var(--surface-2);
    border-radius: 50%;
    width: 28px;
    height: 28px;
    padding: 0;
    line-height: 1;
    color: var(--text-2);
    display: inline-flex;
    align-items: center;
    justify-content: center;
  }

  .controls {
    display: flex;
    flex-direction: column;
    gap: 12px;
    margin-top: 8px;
  }

  /* v3 §3：底部栏展开/收起的轻微滑动过渡（200ms 内） */
  .dock-anim {
    animation: dock-in 0.2s ease;
  }

  @keyframes dock-in {
    from {
      opacity: 0;
      transform: translateY(8px);
    }
    to {
      opacity: 1;
      transform: translateY(0);
    }
  }

  /* 收起态：只留一行最小控制条 */
  .dock {
    display: flex;
    align-items: center;
    gap: 12px;
    margin-top: 8px;
    padding-top: 10px;
    padding-bottom: 10px;
  }

  .play-mini {
    width: 40px;
    height: 40px;
    min-width: 40px;
    border-radius: 50%;
    background: var(--accent);
    color: #fff;
    padding: 0;
    display: flex;
    align-items: center;
    justify-content: center;
  }

  .dock-speed {
    flex: 1;
    font-size: 14px;
    color: var(--text-2);
  }

  .dock-expand {
    background: var(--surface-2);
    border-radius: 50%;
    width: 32px;
    height: 32px;
    padding: 0;
    display: flex;
    align-items: center;
    justify-content: center;
    color: var(--text-2);
  }

  .row {
    display: flex;
    gap: 8px;
    align-items: center;
    flex-wrap: wrap;
  }

  .play-row {
    flex-wrap: nowrap;
  }

  /* v2 §2：主播放键 52px 圆形 */
  .play-main {
    width: 52px;
    height: 52px;
    min-width: 52px;
    border-radius: 50%;
    background: var(--accent);
    color: #fff;
    padding: 0;
    display: flex;
    align-items: center;
    justify-content: center;
  }

  /* v2 §2：功能按钮 36–40px 胶囊 */
  .capsule {
    height: 38px;
    padding: 0 14px;
    border-radius: 999px;
    background: var(--surface-2);
    color: var(--text);
    font-size: 14px;
    display: inline-flex;
    align-items: center;
    gap: 4px;
  }

  .capsule.sm {
    height: 32px;
    padding: 0 10px;
    font-size: 13px;
  }

  .capsule.on {
    background: var(--accent-soft);
    color: var(--accent-text);
  }

  .capsule:disabled {
    opacity: 0.45;
    cursor: default;
  }

  .ctl {
    display: flex;
    flex-direction: column;
    gap: 4px;
    font-size: 14px;
    color: var(--text-2);
    flex: 1;
    min-width: 140px;
  }

  .ctl.grow {
    flex: 1;
  }

  /* 氛围音小圆片横排（Moodist 风格） */
  .amb-block {
    display: flex;
    flex-direction: column;
    gap: 8px;
  }

  .chips {
    display: flex;
    gap: 6px;
    overflow-x: auto;
    padding-bottom: 2px;
    scrollbar-width: none;
  }

  .chips::-webkit-scrollbar {
    display: none;
  }

  .chip {
    height: 36px;
    padding: 0 12px;
    border-radius: 999px;
    background: var(--surface-2);
    color: var(--text-2);
    font-size: 13px;
    white-space: nowrap;
    display: inline-flex;
    align-items: center;
    gap: 6px;
    flex-shrink: 0;
  }

  .chip.on {
    background: var(--accent-soft);
    color: var(--accent-text);
  }

  .vol-rows {
    display: flex;
    flex-direction: column;
    gap: 4px;
  }

  .vol-row {
    display: flex;
    align-items: center;
    gap: 10px;
    font-size: 13px;
    color: var(--text-2);
  }

  /* 字体格子：一个按钮，点开紧凑面板 */
  .font-cell {
    position: relative;
  }

  .backdrop {
    position: fixed;
    inset: 0;
    z-index: 90;
  }

  .font-pop {
    position: absolute;
    bottom: calc(100% + 8px);
    left: 0;
    z-index: 95;
    width: 264px;
    max-height: min(70vh, 560px);
    overflow-y: auto;
    background: #fff;
    border-radius: var(--radius-md);
    box-shadow: 0 8px 30px rgba(0, 0, 0, 0.12);
    padding: 14px;
    display: flex;
    flex-direction: column;
    gap: 12px;
  }

  .font-grid {
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 8px;
  }

  .lang-row {
    display: flex;
    align-items: center;
    gap: 6px;
    flex-wrap: wrap;
  }

  .voice-sec {
    display: flex;
    flex-direction: column;
    gap: 8px;
    border-top: 1px solid var(--surface-2);
    padding-top: 12px;
  }

  .sec-title {
    font-size: 13px;
    font-weight: 700;
    margin: 0;
  }

  .about-note {
    font-size: 12px;
    color: var(--text-3);
    line-height: 1.6;
    margin: 0;
  }

  .status {
    text-align: center;
    padding: 32px;
  }

  /* 目录 / 回顾抽屉 */
  .drawer {
    position: fixed;
    top: 0;
    right: 0;
    bottom: 0;
    width: min(340px, 88vw);
    background: #fff;
    z-index: 95;
    box-shadow: -8px 0 30px rgba(0, 0, 0, 0.12);
    display: flex;
    flex-direction: column;
    padding: 16px;
  }

  .drawer-head {
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 8px;
    padding-bottom: 12px;
  }

  .tabs {
    display: flex;
    gap: 4px;
    background: var(--surface-1);
    border-radius: 999px;
    padding: 3px;
  }

  .tabs button {
    height: 32px;
    padding: 0 12px;
    border-radius: 999px;
    background: none;
    font-size: 13px;
    color: var(--text-2);
  }

  .tabs button.active {
    background: #fff;
    color: var(--text);
    font-weight: 600;
  }

  .chapter-list {
    list-style: none;
    margin: 0;
    padding: 0;
    overflow-y: auto;
  }

  .chapter-item {
    display: flex;
    justify-content: space-between;
    align-items: baseline;
    gap: 10px;
    width: 100%;
    text-align: left;
    background: none;
    padding: 10px 8px;
    border-radius: var(--radius-sm);
    font-size: 14px;
  }

  .chapter-item.lv1 {
    font-weight: 700;
    background: var(--surface-1);
    margin-top: 6px;
  }

  .chapter-item.current {
    color: var(--accent-text);
  }

  .chapter-title {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .node-list {
    overflow-y: auto;
    display: flex;
    flex-direction: column;
    gap: 4px;
  }

  .node-group {
    font-size: 13px;
    font-weight: 700;
    margin: 10px 0 2px;
    color: var(--text-2);
  }

  .node-item {
    display: flex;
    align-items: center;
    gap: 4px;
    background: var(--surface-1);
    border-radius: var(--radius-sm);
    padding: 6px 8px;
  }

  .node-main {
    flex: 1;
    display: flex;
    gap: 8px;
    align-items: flex-start;
    background: none;
    padding: 0;
    text-align: left;
    min-width: 0;
  }

  .node-kind {
    flex-shrink: 0;
    width: 22px;
    height: 22px;
    border-radius: 6px;
    background: var(--accent-soft);
    color: var(--accent-text);
    display: flex;
    align-items: center;
    justify-content: center;
    margin-top: 2px;
  }

  .node-text {
    display: flex;
    flex-direction: column;
    gap: 2px;
    min-width: 0;
  }

  .node-title {
    font-size: 14px;
    font-weight: 600;
  }

  .node-summary {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    max-width: 100%;
  }

  .node-ops {
    display: flex;
    gap: 2px;
    flex-shrink: 0;
  }

  .mini-op {
    background: none;
    padding: 4px 6px;
    color: var(--text-3);
    display: inline-flex;
    align-items: center;
    justify-content: center;
  }

  .rename-input {
    font: inherit;
    font-size: 13px;
    border: 1px solid var(--surface-3);
    border-radius: 8px;
    padding: 4px 8px;
    width: 110px;
    background: #fff;
  }

  /* 简约模式：严格单行传送带 */
  .minimal-view {
    flex: 1;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 24px;
    min-height: 80vh;
    padding: 0 12px;
  }

  /* 横屏：行占满宽度、字号自适应放大、上下居中 */
  .minimal-view.landscape {
    min-height: 86vh;
    padding: 0 28px;
  }

  .min-line {
    width: 100%;
    overflow: hidden;
    white-space: nowrap;
    font-family: var(--read-font);
    font-size: var(--read-size);
    line-height: 1.8;
    text-align: left;
    touch-action: none;
    user-select: none;
    cursor: pointer;
  }

  .min-strip {
    display: inline-block;
    white-space: nowrap;
    will-change: transform;
  }

  .min-strip span {
    display: inline-block;
  }

  .tk-before {
    color: var(--text-3);
  }

  .tk-focus {
    color: #fff;
    background: var(--accent);
    border-radius: 4px;
    padding: 0 2px;
    margin: 0 -2px;
    font-weight: 700;
  }

  .min-hint {
    text-align: center;
  }

  .orb {
    position: fixed;
    z-index: 80;
    width: 40px;
    height: 40px;
    border-radius: 50%;
    background: rgba(255, 255, 255, 0.88);
    border: 1px solid var(--surface-3);
    box-shadow: 0 4px 14px rgba(0, 0, 0, 0.1);
    color: var(--accent);
    padding: 0;
    display: flex;
    align-items: center;
    justify-content: center;
    touch-action: none;
    cursor: grab;
  }

  .orb-menu {
    position: fixed;
    z-index: 85;
    width: 170px;
    background: #fff;
    border-radius: var(--radius-md);
    box-shadow: 0 8px 30px rgba(0, 0, 0, 0.14);
    padding: 10px;
    display: flex;
    flex-direction: column;
    gap: 8px;
  }

  .orb-speed {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 6px;
    font-size: 14px;
  }

  /* v4.2 §1：悬浮球菜单里的段位与朗读态 */
  .orb-seg {
    margin: 0;
    font-size: 13px;
    color: var(--text-2);
    text-align: center;
  }

  /* v4.2 §3：睡眠定时入口与弹出菜单 */
  .timer-cell {
    position: relative;
  }

  .timer-pop {
    position: absolute;
    bottom: calc(100% + 8px);
    left: 0;
    z-index: 95;
    width: 200px;
    background: #fff;
    border-radius: var(--radius-md);
    box-shadow: 0 8px 30px rgba(0, 0, 0, 0.12);
    padding: 12px;
    display: flex;
    flex-direction: column;
    gap: 6px;
  }

  .timer-opt {
    width: 100%;
    text-align: left;
    background: var(--surface-1);
    border-radius: var(--radius-sm);
    padding: 9px 12px;
    font-size: 14px;
    color: var(--text);
  }

  .timer-opt.danger {
    background: none;
    color: #c2410c;
  }

  /* v4.2 §2：节点导出/导入工具条与已删除区 */
  .node-tools {
    display: flex;
    gap: 8px;
    padding-bottom: 8px;
  }

  .node-item.deleted {
    opacity: 0.65;
  }

  .restore-op {
    color: var(--accent-text);
    font-size: 13px;
    gap: 2px;
  }
</style>
