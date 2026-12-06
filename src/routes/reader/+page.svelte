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
    formatRecency,
    lineDurationSecs,
    nextReadable,
    snapWordWindow,
    splitFocusUnits,
    unitDelayMs,
    wrapDocument,
    wpmAtSpeed,
    type CharStream,
  } from "$lib/reader";
  import { cacheProgress, readCachedProgress } from "$lib/progressStore";
  import { AMBIENCE_DEFS, AmbienceMixer, type AmbienceId } from "$lib/ambience";
  import { VOICE_OPTIONS, VoiceTts, type LoadProgress, type TtsDiagnostics, type TtsLang } from "$lib/tts";
  import { sfx, type SfxId, type SfxSettings } from "$lib/sfx";
  import { DUR, reducedMotion } from "$lib/motion";
  import { applyNightTheme, getNightAuto, resolveNight, setNightAuto, setNightManual } from "$lib/night";
  import Icon from "$lib/Icon.svelte";
  import { ambHint, ambLabel, diagText, dict, fontLabel, lang, setLang, t } from "$lib/i18n";
  import Slider from "$lib/Slider.svelte";
  import type { IconName } from "$lib/icons";
  import type {
    Bookmark,
    Chapter,
    FlowDocument,
    HistoryEntry,
    NodeState,
    ReaderLine,
    ReviewNode,
  } from "$lib/types";

  // ---------- 字体选项（v2 §2.2：收进一个按钮格子，功能不减） ----------
  const FONTS = [
    { key: "song", family: '"Noto Serif SC", "Songti SC", serif' },
    { key: "hei", family: '"PingFang SC", "Microsoft YaHei", "Noto Sans SC", sans-serif' },
    { key: "kai", family: '"Kaiti SC", "KaiTi", "STKaiti", serif' },
    { key: "yuan", family: '"Yuanti SC", "YouYuan", "Noto Sans SC", sans-serif' },
  ];
  const FONT_CSS: Record<string, string> = Object.fromEntries(
    FONTS.map((f) => [f.key, f.family]),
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
  let drawerTab = $state<"chapters" | "nodes" | "bookmarks">("chapters");
  let nodeNames = $state<Record<string, string>>({});
  let nodeDeleted = $state<string[]>([]);
  let renamingNode = $state<string | null>(null);
  let nodeFileInput: HTMLInputElement | null = $state(null);
  // v4.3 §1：节点按章节筛选（从“本章小结”点进来时只看本章）。
  let nodeChapterFilter = $state<string | null>(null);

  // v4.3 §1：书签（抽屉第三个 tab）与阅读记录（随进度保存）。
  let bookmarks = $state<Bookmark[]>([]);
  let history = $state<HistoryEntry[]>([]);
  let renamingBm = $state<string | null>(null);
  let bmSwipe = $state<Record<string, number>>({});
  let bmDragId = $state<string | null>(null);
  let bmJustSwiped = false;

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
  let lastTickPara = -1;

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

  // v4.3 §2：读完自动进下一章（默认开，设置里可关）+ 3 秒倒计时。
  const AUTO_NEXT_KEY = "flowreader-auto-next";
  let autoNext = $state(true);
  let nextOffer = $state<{ chapter: Chapter; secsLeft: number | null } | null>(null);
  let nextTick: ReturnType<typeof setInterval> | null = null;

  // v4.3 §4：悬浮球可拖动 + 不挡字（吸附边缘、近焦点时淡出、可隐藏）。
  const ORB_HIDDEN_KEY = "flowreader-orb-hidden";
  let orbHidden = $state(false);
  let orbDragging = $state(false);
  let orbSnapping = $state(false);
  let orbSnapTimer: ReturnType<typeof setTimeout> | null = null;

  // ---------- v5：音效 / 动效状态 ----------
  /** 音效与触觉设置（与首页共用一份 localStorage 偏好）。 */
  let sfxSettings = $state<SfxSettings>({ ...sfx.settings });
  /** 焦点滑行标记：当前焦点单元的位置，40ms 平滑滑过去。 */
  let focusLineEl = $state<HTMLParagraphElement | null>(null);
  let marker = $state({ x: 0, y: 0, w: 0, h: 0 });
  /** 章节切换过渡：out（旧章下沉 200ms）→ 换内容 → in（新章浮现 300ms）。 */
  let chapTransition = $state<"" | "out" | "in">("");
  /** 睡眠定时到点：屏幕缓缓变暗 1.5s。 */
  let sleepDim = $state(false);

  function setSfx(patch: Partial<SfxSettings>) {
    sfx.saveSettings(patch);
    sfxSettings = { ...sfx.settings };
  }

  /** v5：全局点按音效——按钮默认 click；可用 data-sfx 指定别的音效或 none。 */
  function onGlobalClick(e: MouseEvent) {
    const el = (e.target as HTMLElement | null)?.closest("button");
    if (!el || el.disabled) return;
    const flag = el.getAttribute("data-sfx");
    if (flag === "none") return;
    void sfx.play((flag as SfxId) ?? "click");
  }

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

  // v5：焦点滑行标记的位置（跟着 .u-focus 走，CSS 里 40ms 过渡）。
  $effect(() => {
    if (!focusLineEl || focusUnitClamped < 0 || focusUnits.length === 0) return;
    void tick().then(() => {
      const el = focusLineEl?.querySelector<HTMLElement>(".u-focus");
      if (!el) return;
      marker = {
        x: el.offsetLeft,
        y: el.offsetTop,
        w: el.offsetWidth,
        h: el.offsetHeight,
      };
    });
  });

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

  // v4.3 §1/§2：是否在当前章节的最后一行（显示本章小结与下一章卡片）。
  const lastLineOfChapter = $derived.by(() => {
    if (!currentChapter) return -1;
    let last = -1;
    for (let i = 0; i < lines.length; i++) {
      if (lines[i].paraIndex <= currentChapter.end_para) last = i;
      else break;
    }
    return last;
  });
  const isChapterEnd = $derived(
    currentChapter !== null && lastLineOfChapter >= 0 && index >= lastLineOfChapter,
  );
  const nextChapter = $derived.by(() => {
    if (!currentChapter) return null;
    const i = chapters2.findIndex((c) => c.start_para === currentChapter!.start_para);
    return i >= 0 ? (chapters2[i + 1] ?? null) : null;
  });
  const isBookEnd = $derived(
    isChapterEnd && currentChapter !== null && nextChapter === null && chapters2.length > 0,
  );

  // v5：读到章末时播一次庆祝小琶音（只在进入章末的那一下响，翻回来再读会再响一次）。
  let lastChapterEnd = false;
  $effect(() => {
    const atEnd = isChapterEnd;
    if (atEnd && !lastChapterEnd) void sfx.play("chapter-done");
    lastChapterEnd = atEnd;
  });

  // v4.3 §4：焦点词滑到悬浮球附近时，球自动再淡一档（或滑开）。
  const orbNearFocus = $derived.by(() => {
    if (!minimal || !charStream || orbHidden) return false;
    const focusX = 12 + stripXSnapped + (charIndex - minWin.start) * (minCharW || minFontSize);
    const focusY = window.innerHeight * 0.5;
    return (
      Math.abs(focusX - (orbPos.x + 20)) < 110 &&
      Math.abs(focusY - (orbPos.y + 20)) < 150
    );
  });
  const orbShift = $derived(
    orbNearFocus ? (orbPos.x + 20 < window.innerWidth / 2 ? -12 : 12) : 0,
  );
  const orbMenuStyle = $derived.by(() => {
    const left = Math.min(Math.max(8, orbPos.x - 130), window.innerWidth - 178);
    const below = orbPos.y < window.innerHeight / 2;
    const top = below ? orbPos.y + 48 : Math.max(8, orbPos.y - 320);
    return `left: ${left}px; top: ${top}px;`;
  });

  // 回顾节点（未删除的），按章节分组；从“本章小结”点进来时只看本章。
  const visibleNodes = $derived.by(() => {
    const nodes = ((doc as FlowDocument | null)?.nodes ?? []).filter(
      (n) => !nodeDeleted.includes(n.id),
    );
    const filtered = nodeChapterFilter
      ? nodes.filter((n) => n.chapter === nodeChapterFilter)
      : nodes;
    const groups: { chapter: string; items: ReviewNode[] }[] = [];
    for (const n of filtered) {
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
  function sleepLeftText(): string {
    if (!sleepTimer) return "";
    if (sleepTimer.kind === "chapter") return t().sleepChapter;
    const s = sleepLeftSecs;
    if (s >= 60) return t().sleepLeftMin(Math.ceil(s / 60));
    return t().sleepLeftSec(String(s).padStart(2, "0"));
  }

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
    // v4.3 §3：窗口两端对齐到单词边界，绝不从单词中间截断。
    const raw = snapWordWindow(
      charStream.text,
      Math.max(0, charIndex - 80),
      Math.min(charStream.text.length, charIndex + 160),
    );
    return { start: raw.start, chars: [...charStream.text.slice(raw.start, raw.end)] };
  });
  const stripX = $derived(
    Math.round(minLineW * 0.33) - (charIndex - minWin.start) * (minCharW || minFontSize),
  );
  // v4.3 §3：行首单词若被切在中间，把整条带子右移，让词首完整露出来。
  const stripXSnapped = $derived.by(() => {
    if (!charStream || minCharW <= 0) return stripX;
    const edgeIdx = charIndex - Math.round((minLineW * 0.33) / minCharW);
    if (edgeIdx <= 0 || edgeIdx >= charStream.text.length) return stripX;
    const snapped = snapWordWindow(charStream.text, edgeIdx, edgeIdx);
    return stripX + (edgeIdx - snapped.start) * minCharW;
  });

  function showToast(msg: string) {
    toastMsg = msg;
    toastKey++;
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(() => (toastMsg = ""), 2000);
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

  /** 阅读记录（v4.3 §1）：最近读过的章节，最多 10 条，当前章节置顶。 */
  function historyForNow(): HistoryEntry[] {
    if (!currentChapter) return history;
    const entry: HistoryEntry = {
      chapter: currentChapter.title,
      para_index: currentPara,
      line_index: index,
      updated_at: Math.floor(Date.now() / 1000),
    };
    const rest = history.filter((h) => h.chapter !== entry.chapter);
    return [entry, ...rest].slice(0, 10);
  }

  async function saveProgress() {
    const payload = {
      book_id: bookId,
      line_index: index,
      speed,
      ambience: amb.getState(),
      nodes: nodeStateList(),
      bookmarks,
      history: historyForNow(),
      updated_at: Math.floor(Date.now() / 1000),
    };
    history = payload.history;
    try {
      await invoke("save_progress", { progress: payload });
    } catch {
      /* 网页预览模式下后端不可用，忽略 */
    }
    // v4.3 §1：预览模式下进度也缓存在本地，阅读记录与书签重开仍在。
    cacheProgress(payload);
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
        sfx.setDucked(true);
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
        sfx.setDucked(false);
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
      // v4.3 §2：跨过章末段 = 读完一章，停下并给出下一章（3 秒后自动进）。
      const chBefore = currentChapter;
      index = ni;
      if (chBefore && lines[ni].paraIndex > chBefore.end_para) {
        setPlaying(false);
        offerNextChapter(chBefore);
        return;
      }
      void saveProgress();
    }
  }

  /** v4.3 §2：读完一章，文末出现下一章卡片 + 3 秒倒计时自动进（可取消）。 */
  function offerNextChapter(finished: Chapter) {
    const idx = chapters2.findIndex(
      (c) => c.title === finished.title && c.start_para === finished.start_para,
    );
    const next = idx >= 0 ? chapters2[idx + 1] : undefined;
    if (!next) {
      // 最后一章：本书读完（文末静态卡片会显示）。
      showToast(t().bookFinished);
      return;
    }
    nextOffer = { chapter: next, secsLeft: autoNext ? 3 : null };
    if (!autoNext) return;
    if (nextTick) clearInterval(nextTick);
    nextTick = setInterval(() => {
      if (!nextOffer) {
        if (nextTick) clearInterval(nextTick);
        nextTick = null;
        return;
      }
      const left = (nextOffer.secsLeft ?? 0) - 0.1;
      if (left <= 0) {
        if (nextTick) clearInterval(nextTick);
        nextTick = null;
        const ch = nextOffer.chapter;
        nextOffer = null;
        jumpToPara(ch.start_para);
        setPlaying(true);
      } else {
        nextOffer = { ...nextOffer, secsLeft: Math.round(left * 10) / 10 };
      }
    }, 100);
  }

  function enterNextChapter() {
    if (!nextOffer) return;
    if (nextTick) {
      clearInterval(nextTick);
      nextTick = null;
    }
    const ch = nextOffer.chapter;
    nextOffer = null;
    jumpToPara(ch.start_para);
    setPlaying(true);
  }

  function enterChapter(c: Chapter) {
    jumpToPara(c.start_para);
    setPlaying(true);
  }

  function cancelNextOffer() {
    if (nextTick) {
      clearInterval(nextTick);
      nextTick = null;
    }
    nextOffer = null;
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

  /** 某段属于哪一章（level ≤ 2 的最近一章）。 */
  function chapterAtPara(para: number): Chapter | null {
    let cur: Chapter | null = null;
    for (const c of chapters2) {
      if (c.start_para <= para) cur = c;
      else break;
    }
    return cur;
  }

  /**
   * v5：跳行统一入口。跨章时播放章节提示音（先听到再看到），新章做 300ms 浮现；
   * 从目录点章节时（sink=true）额外先让旧章下沉淡出 200ms。
   */
  function goToLine(target: number, sink = false) {
    if (target < 0 || target >= lines.length) return;
    playToken++;
    voice.stop();
    const changed =
      chapterAtPara(lines[target].paraIndex)?.start_para !==
      currentChapter?.start_para;
    const apply = () => {
      index = target;
      focusStepper.reset(0);
      restartLoop();
      void saveProgress();
    };
    const animate = changed && !reducedMotion();
    if (changed) {
      void sfx.play("page-chime");
      sfx.haptic(10);
    }
    if (animate && sink) {
      chapTransition = "out";
      setTimeout(() => {
        apply();
        chapTransition = "in";
        setTimeout(() => (chapTransition = ""), DUR.scene);
      }, 200);
      return;
    }
    apply();
    if (animate) {
      chapTransition = "in";
      setTimeout(() => (chapTransition = ""), DUR.scene);
    }
  }

  function step(delta: number) {
    goToLine(delta > 0 ? nextReadable(lines, index + 1) : index - 1);
  }

  function jumpToPara(paraIndex: number, sink = false) {
    const li = lines.findIndex(
      (l) => l.paraIndex >= paraIndex && l.text.trim() !== "",
    );
    if (li >= 0) goToLine(li, sink);
  }

  // ---------- 氛围音（v2 §1，v4 §1：真实录音为主） ----------
  async function toggleAmb(id: AmbienceId) {
    const label = AMBIENCE_DEFS.find((d) => d.id === id)?.label ?? id;
    if (amb.isActive(id)) {
      amb.stop(id);
      const next = { ...ambActive };
      delete next[id];
      ambActive = next;
      showToast(t().ambClosed(label));
    } else {
      const ok = await amb.toggle(id);
      if (ok) {
        ambActive = { ...ambActive, [id]: amb.volumeOf(id) };
        showToast(t().ambOpened(label));
      } else {
        showToast(t().ambFailed(label));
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
    showToast(ambMuted ? t().ambMuted : t().ambUnmuted);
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
    showToast(t().trialBusy);
    sfx.setDucked(true);
    const res = await voice.trial(id);
    sfx.setDucked(false);
    trialBusy = null;
    if (res.ok) {
      showToast(
        res.engine === "system"
          ? t().trialOkSystem
          : t().trialOkEngine(res.engine === "kokoro" ? "Kokoro" : "Piper"),
      );
    } else {
      showToast(t().trialFailed(diagText(res.reason ?? t().unknownReason)));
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
      showToast(t().nodeDeleted);
    }
  }

  function restoreNode(id: string) {
    nodeDeleted = nodeDeleted.filter((x) => x !== id);
    void saveProgress();
    showToast(t().nodeRestored);
  }

  /** 导出节点与书签为 JSON 文件（换设备导入用；v4.3 §1：书签与节点同一份）。 */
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
      bookmarks: bookmarks.map((b) => ({
        id: b.id,
        para_index: b.para_index,
        line_index: b.line_index,
        note: b.note,
        created_at: b.created_at,
      })),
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
    showToast(
      bookmarks.length > 0
        ? t().exportNodes(nodeCount, bookmarks.length)
        : t().exportNodesOnly,
    );
  }

  /** 导入节点 JSON：按 id 合并改名/删除态，不在本书中的跳过并告知。 */
  async function importNodesFile(file: File) {
    try {
      const data = JSON.parse(await file.text());
      const arr = Array.isArray(data?.nodes) ? data.nodes : null;
      if (!arr) {
        showToast(t().importBadFormat);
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
      // v4.3 §1：同一份 JSON 里的书签一起导入（按 id 去重，段号超出本书的跳过）。
      let bmApplied = 0;
      let bmSkipped = 0;
      const bmArr = Array.isArray(data?.bookmarks) ? data.bookmarks : null;
      if (bmArr) {
        const maxPara = doc?.paragraphs.length ?? 0;
        const existing = new Set(bookmarks.map((b) => b.id));
        const next = [...bookmarks];
        for (const item of bmArr) {
          if (
            !item ||
            typeof item.id !== "string" ||
            typeof item.para_index !== "number" ||
            item.para_index < 0 ||
            item.para_index >= maxPara ||
            existing.has(item.id)
          ) {
            bmSkipped++;
            continue;
          }
          next.push({
            id: item.id,
            para_index: item.para_index,
            line_index: typeof item.line_index === "number" ? item.line_index : 0,
            note: typeof item.note === "string" ? item.note : "",
            created_at: typeof item.created_at === "number" ? item.created_at : Date.now() / 1000,
          });
          existing.add(item.id);
          bmApplied++;
        }
        bookmarks = next;
      }
      void saveProgress();
      showToast(t().importDone(applied, bmApplied, skipped + bmSkipped));
    } catch {
      showToast(t().importParseFail);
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
    showToast(t().sleepSet(minutes));
  }

  function startChapterTimer() {
    sleepTimer = { kind: "chapter" };
    timerPopOpen = false;
    ensureSleepTick();
    showToast(t().sleepChapterSet);
  }

  function cancelSleepTimer() {
    sleepTimer = null;
    sleepLeftSecs = 0;
    timerPopOpen = false;
    showToast(t().sleepCancelled);
  }

  /** 定时到点：朗读停、流动停、氛围音淡出停止，进度已保存。 */
  function fireSleepTimer() {
    if (!sleepTimer) return;
    sleepTimer = null;
    sleepLeftSecs = 0;
    if (minimal) setMinPlaying(false);
    else setPlaying(false);
    amb.fadeOutStop(1500);
    // v5：定时结束音 + 屏幕缓缓变暗 1.5s（与氛围音淡出同步）。
    void sfx.play("timer-chime");
    sfx.haptic([10, 40, 10]);
    sleepDim = true;
    setTimeout(() => (sleepDim = false), 1600);
    showToast(t().sleepFired);
    void saveProgress();
  }

  // ---------- 夜间护眼模式（v4.2 §4） ----------
  function toggleNight() {
    night = setNightManual(!night);
    nightAuto = getNightAuto();
    showToast(night ? t().nightOn : t().nightOff);
  }

  function toggleNightAuto() {
    nightAuto = !nightAuto;
    night = setNightAuto(nightAuto);
    showToast(nightAuto ? t().nightAutoOn : t().nightAutoOff);
  }

  // ---------- v4.3 §1：抽屉打开（带 tab 与章节筛选）；书签 ----------
  function openDrawer(tab: "chapters" | "nodes" | "bookmarks", chapter?: string | null) {
    drawerTab = tab;
    nodeChapterFilter = chapter ?? null;
    drawerOpen = true;
  }

  /** v5：小圆点从按钮沿弧线飞到顶部进度线，告诉用户“书签去哪了”。 */
  function flyToProgress(from: HTMLElement) {
    try {
      const dot = document.createElement("span");
      dot.className = "fly-dot";
      const r = from.getBoundingClientRect();
      dot.style.left = `${r.left + r.width / 2}px`;
      dot.style.top = `${r.top + r.height / 2}px`;
      document.body.appendChild(dot);
      const dx = window.innerWidth / 2 - (r.left + r.width / 2);
      const dy = 6 - (r.top + r.height / 2);
      const anim = dot.animate(
        [
          { transform: "translate(0, 0) scale(1)", opacity: 1 },
          {
            transform: `translate(${dx * 0.5}px, ${dy * 0.5 - 50}px) scale(0.8)`,
            opacity: 1,
            offset: 0.55,
          },
          { transform: `translate(${dx}px, ${dy}px) scale(0.3)`, opacity: 0 },
        ],
        { duration: 400, easing: "cubic-bezier(0.33, 1, 0.68, 1)" },
      );
      anim.onfinish = () => dot.remove();
    } catch {
      /* 忽略 */
    }
  }

  function addBookmark(from?: HTMLElement) {
    const line = lines[index];
    if (!line) return;
    if (bookmarks.some((b) => b.line_index === index)) {
      showToast(t().bookmarkExists);
      return;
    }
    bookmarks = [
      {
        id: `bm-${Date.now()}`,
        para_index: line.paraIndex,
        line_index: index,
        note: "",
        created_at: Math.floor(Date.now() / 1000),
      },
      ...bookmarks,
    ];
    void saveProgress();
    showToast(t().bookmarkAdded(line.paraIndex + 1));
    void sfx.play("bookmark-pop");
    sfx.haptic(10);
    if (from && !reducedMotion()) {
      from.animate(
        [
          { transform: "scale(1)" },
          { transform: "scale(1.15)" },
          { transform: "scale(1)" },
        ],
        { duration: 200, easing: "ease-out" },
      );
      flyToProgress(from);
    }
  }

  function renameBookmark(id: string, note: string) {
    bookmarks = bookmarks.map((b) => (b.id === id ? { ...b, note } : b));
    void saveProgress();
  }

  function deleteBookmark(id: string) {
    bookmarks = bookmarks.filter((b) => b.id !== id);
    void saveProgress();
    showToast(t().bookmarkDeleted);
  }

  function jumpToBookmark(b: Bookmark) {
    if (bmJustSwiped) return;
    drawerOpen = false;
    jumpToPara(b.para_index);
    showToast(t().bookmarkJump(b.para_index + 1));
  }

  /** 书签左滑：露出删除按钮（滑到 -72px 停住，点“删除”才删）。 */
  function onBmPointerDown(b: Bookmark) {
    return (e: PointerEvent) => {
      bmDragId = b.id;
      dragHandler(
        (dx) => {
          bmSwipe = { ...bmSwipe, [b.id]: Math.min(0, Math.max(-72, dx)) };
        },
        (moved) => {
          bmDragId = null;
          if (!moved) return;
          const x = bmSwipe[b.id] ?? 0;
          bmSwipe = { ...bmSwipe, [b.id]: x <= -60 ? -72 : 0 };
          if (x <= -60) {
            bmJustSwiped = true;
            setTimeout(() => (bmJustSwiped = false), 300);
          }
        },
      )(e);
    };
  }

  // ---------- v4.3 §2/§4：自动进章与悬浮球隐藏开关（设置里） ----------
  function toggleAutoNext() {
    autoNext = !autoNext;
    try {
      localStorage.setItem(AUTO_NEXT_KEY, autoNext ? "1" : "0");
    } catch {
      /* 忽略 */
    }
    showToast(autoNext ? t().autoNextOn : t().autoNextOff);
  }

  function setOrbHidden(v: boolean) {
    orbHidden = v;
    try {
      localStorage.setItem(ORB_HIDDEN_KEY, v ? "1" : "0");
    } catch {
      /* 忽略 */
    }
    if (v) orbMenuOpen = false;
    showToast(v ? t().orbHidden : t().orbShown);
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
    lastTickPara = -1;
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
      // v5：逐行流动 tick（默认关）——每进一个新段落响一个极轻的 tick。
      const p = charStream.paraOf[Math.min(charIndex, charStream.paraOf.length - 1)] ?? 0;
      if (p !== lastTickPara) {
        lastTickPara = p;
        void sfx.play("flow-tick");
      }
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
      sfx.setDucked(true);
      const res = await voice.speak(text, speed, {
        onTime: (elapsed) => {
          minSegAudioMs = elapsed * 1000;
          minSegAudioAt = performance.now();
        },
      });
      sfx.setDucked(false);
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
      showToast(t().chapterDoneMinimal);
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

  // v4.3 §4：悬浮球可拖动——按住拖动沿边缘走，松手吸附最近边缘（左/右），
  // 150ms 缓动；点按（未拖动）才展开菜单。拖动时用窗口级监听，不依赖
  // 指针捕获，避免手指滑出按钮后丢事件。
  function onOrbPointerDown(e: PointerEvent) {
    e.preventDefault();
    e.stopPropagation();
    const startX = e.clientX;
    const startY = e.clientY;
    const startLeft = orbPos.x;
    const startTop = orbPos.y;
    let moved = false;
    orbDragging = true;
    orbSnapping = false;
    orbMenuOpen = false;
    const onMove = (ev: PointerEvent) => {
      const dx = ev.clientX - startX;
      const dy = ev.clientY - startY;
      if (Math.abs(dx) > 6 || Math.abs(dy) > 6) moved = true;
      if (moved) {
        orbPos = {
          x: Math.min(Math.max(0, startLeft + dx), window.innerWidth - 48),
          y: Math.min(Math.max(0, startTop + dy), window.innerHeight - 48),
        };
      }
    };
    const onUp = () => {
      window.removeEventListener("pointermove", onMove);
      window.removeEventListener("pointerup", onUp);
      window.removeEventListener("pointercancel", onUp);
      orbDragging = false;
      if (!moved) {
        orbMenuOpen = true;
      } else {
        // 松手吸附最近边缘（左/右），150ms 缓动。
        orbSnapping = true;
        orbPos = {
          x: orbPos.x + 20 < window.innerWidth / 2 ? 8 : Math.max(8, window.innerWidth - 56),
          y: orbPos.y,
        };
        if (orbSnapTimer) clearTimeout(orbSnapTimer);
        orbSnapTimer = setTimeout(() => (orbSnapping = false), 200);
      }
    };
    window.addEventListener("pointermove", onMove);
    window.addEventListener("pointerup", onUp);
    window.addEventListener("pointercancel", onUp);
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
  function setDock(open: boolean) {
    if (dockOpen === open) return;
    dockOpen = open;
    void sfx.play("click");
  }

  function onPageTap(e: MouseEvent) {
    const t = e.target as HTMLElement;
    if (
      t.closest(
        ".controls, .dock, .drawer, .font-pop, .timer-pop, .orb-menu, .topbar, .toast, .backdrop",
      )
    ) {
      return;
    }
    setDock(false);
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
    // v5：音效设置 + 全局点按音效（所有按钮默认 click，data-sfx 可覆盖）。
    sfxSettings = { ...sfx.settings };
    document.addEventListener("click", onGlobalClick, true);
    updateOrientation();
    window.addEventListener("resize", onResize);
    try {
      const savedFont = localStorage.getItem(FONT_PREF_KEY);
      if (savedFont && FONT_CSS[savedFont]) fontKey = savedFont;
      // v4.3 §2/§4：自动进章与悬浮球隐藏偏好（默认自动进章开、悬浮球显示）。
      try {
        if (localStorage.getItem(AUTO_NEXT_KEY) === "0") autoNext = false;
        if (localStorage.getItem(ORB_HIDDEN_KEY) === "1") orbHidden = true;
      } catch {
        /* 忽略 */
      }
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
      const [loadedDoc, savedRaw] = await Promise.all([
        invoke<FlowDocument>("load_document", { source: bookId }),
        invoke<{
          line_index: number;
          speed: number;
          ambience?: { sounds: { id: string; vol: number }[]; muted: boolean };
          nodes?: { id: string; custom_name?: string | null; deleted: boolean }[] | null;
          bookmarks?: Bookmark[] | null;
          history?: HistoryEntry[] | null;
        } | null>("load_progress", {
          bookId,
        }).catch(() => null),
      ]);
      // v4.3 §1：后端无进度时用本地缓存兜底（网页预览模式）。
      const saved = savedRaw ?? readCachedProgress(bookId);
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
        // v4.3 §1：恢复书签与阅读记录。
        if (saved.bookmarks) bookmarks = saved.bookmarks;
        if (saved.history) history = saved.history;
      }
      rewrap();
      if (saved) {
        // 进度按段落对齐到重切后的行
        const keep = lines[Math.min(index, lines.length - 1)];
        if (keep) index = Math.max(0, lines.findIndex((l) => l.paraIndex === keep.paraIndex));
      }
      // v4.3 §1：从首页阅读记录点进来（?para=N）时回到当时位置。
      const paraParam = $page.url.searchParams.get("para");
      if (paraParam) {
        const p = parseInt(paraParam, 10);
        if (!Number.isNaN(p)) jumpToPara(p);
      }
      loading = false;
    } catch (e) {
      error = t().docLoadFail(e instanceof Error ? e.message : String(e));
      loading = false;
      void sfx.play("error-thud");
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
    if (nextTick) clearInterval(nextTick);
    if (orbSnapTimer) clearTimeout(orbSnapTimer);
    amb.stopAll();
    document.removeEventListener("click", onGlobalClick, true);
    sfx.setDucked(false);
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
      setDock(false);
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

  <!-- v5：顶部 2px 阅读进度线（随焦点平滑流动，极简模式也保留）。 -->
  <div class="read-progress" aria-hidden="true">
    <span
      style="transform: scaleX({minimal && charStream ? charIndex / Math.max(1, charStream.text.length) : progressPct / 100});"
    ></span>
  </div>
  {#if sleepDim}
    <div class="sleep-dim" aria-hidden="true"></div>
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
        aria-label={$dict.minAria}
      >
        <div
          class="min-strip"
          style="transform: translateX({stripXSnapped}px); transition: transform {stripStepMs}ms linear;"
        >
          {#each minWin.chars as ch, k}
            {@const rel = minWin.start + k}
            {#if ch === " "}
              <span class="tk-space">&nbsp;</span>
            {:else}
              <span
                class:tk-focus={rel === charIndex}
                class:tk-before={rel < charIndex}
              >{ch}</span>
            {/if}
          {/each}
        </div>
      </div>
      <p class="min-hint muted">{minPlaying ? $dict.minHintPlaying : $dict.minHintPaused}</p>
    </div>
    {#if orbPlaced && !orbHidden}
      <button
        class="orb"
        class:dragging={orbDragging}
        class:snapping={orbSnapping}
        class:faded={orbNearFocus && !orbMenuOpen}
        style="transform: translate({orbPos.x}px, {orbPos.y}px) translateX({orbShift}px);"
        onpointerdown={onOrbPointerDown}
        aria-label={$dict.orbAria}
      >
        <Icon name="orb" size={20} />
      </button>
      {#if orbMenuOpen}
        <div
          class="orb-menu"
          style={orbMenuStyle}
        >
          <button class="capsule" onclick={() => setMinPlaying(!minPlaying)}>
            {minPlaying ? $dict.pause : $dict.resume}
          </button>
          <button class="capsule" class:on={ttsOn} onclick={toggleTtsMinimal}>
            <Icon name="tts" size={15} /> {$dict.readAloud} {$dict.onOff(ttsOn)}
          </button>
          <button class="capsule" class:on={night} onclick={toggleNight}>
            <Icon name="night" size={15} /> {$dict.night} {$dict.onOff(night)}
          </button>
          {#if sleepTimer}
            <button class="capsule" onclick={() => { cancelSleepTimer(); orbMenuOpen = false; }}>
              <Icon name="timer" size={15} /> {$dict.cancelTimer}
            </button>
          {:else}
            <button class="capsule" onclick={() => { startSleepTimer(15); orbMenuOpen = false; }}>
              <Icon name="timer" size={15} /> {$dict.timerMin(15)}
            </button>
            <button class="capsule" onclick={() => { startSleepTimer(30); orbMenuOpen = false; }}>
              <Icon name="timer" size={15} /> {$dict.timerMin(30)}
            </button>
          {/if}
          <button class="capsule" onclick={() => { setOrbHidden(true); orbMenuOpen = false; }}>
            <Icon name="x" size={15} /> {$dict.hideOrb}
          </button>
          <p class="orb-seg">{$dict.paraPos(minParaPos.pos, minParaPos.total)}</p>
          {#if sleepTimer}
            <p class="orb-seg">{sleepLeftText()}</p>
          {/if}
          <div class="orb-speed">
            <button class="capsule" onclick={() => (speed = Math.max(0.5, +(speed - 0.1).toFixed(1)))} aria-label={$dict.speedDown}>
              <Icon name="minus" size={14} />
            </button>
            <span>{speed.toFixed(1)}×</span>
            <button class="capsule" onclick={() => (speed = Math.min(3, +(speed + 0.1).toFixed(1)))} aria-label={$dict.speedUp}>
              <Icon name="plus" size={14} />
            </button>
          </div>
          <button class="capsule" onclick={exitMinimal}>{$dict.exitMinimal}</button>
        </div>
      {/if}
    {/if}
    {#if orbHidden}
      <!-- v4.3 §4：悬浮球隐藏后，右边缘留一个小标签，点一下唤回。 -->
      <button class="orb-tab" onclick={() => setOrbHidden(false)} aria-label={$dict.showOrb}>
        <Icon name="chevron-left" size={16} />
      </button>
    {/if}
  {:else}
    <header class="topbar">
      <button class="back" onclick={() => goto("/")}><Icon name="chevron-left" size={16} /> {$dict.backShelf}</button>
      <div class="title">{bookTitle || "FlowReader"}</div>
      <div class="top-actions">
        <button class="capsule sm" onclick={() => openDrawer("chapters")}><Icon name="book" size={15} /> {$dict.toc}</button>
        <button class="capsule sm" onclick={() => openDrawer("nodes")}><Icon name="bookmark" size={15} /> {$dict.nodes}</button>
        <button class="capsule sm" class:on={sleepTimer !== null} onclick={() => (timerPopOpen = !timerPopOpen)}><Icon name="timer" size={15} /> {$dict.timer}{sleepTimer ? ` · ${sleepLeftText()}` : ""}</button>
        <button class="capsule sm" class:on={night} onclick={toggleNight}><Icon name="night" size={15} /> {$dict.night}</button>
        <button class="capsule sm" onclick={enterMinimal}><Icon name="minimal" size={15} /> {$dict.minimal}</button>
      </div>
    </header>

    {#if loading}
      <div class="bento status skeleton" aria-label={$dict.loadingDoc}>
        <span class="sk-line"></span>
        <span class="sk-line"></span>
        <span class="sk-line"></span>
      </div>
    {:else if error}
      <div class="bento status">
        <p>{error}</p>
        <button class="primary" onclick={() => location.reload()}> {$dict.retry}</button>
      </div>
    {:else}
      {#if ttsLoad}
        <div class="load-bar">
          <p>{diagText(ttsLoad.label, $lang)}{ttsLoad.pct !== null ? ` · ${ttsLoad.pct}%` : ""}</p>
          <div class="bar"><span style="width: {ttsLoad.pct ?? 8}%"></span></div>
        </div>
      {/if}
      {#if ttsOn}
        <!-- v4 §2：音频诊断行——引擎 / 模型 / 音频上下文 / 最近错误，常驻 -->
        <div class="diag">
          <p>
            {$dict.diagRead} {diagText(ttsDiag?.engine ?? $dict.diagNotStarted, $lang)} {$dict.diagModel} {diagText(ttsDiag?.modelState ?? $dict.diagModelNotDownloaded, $lang)} {$dict.diagAudio} {diagText(ttsDiag?.audioState ?? $dict.diagAudioNotCreated, $lang)}
          </p>
          {#if ttsDiag?.lastError}
            <p class="diag-err">{diagText(ttsDiag.lastError, $lang)}</p>
          {/if}
          <p class="muted">{$dict.diagHint}</p>
        </div>
      {/if}

      <!-- 流动阅读区：焦点行居中偏上，上下各两行渐隐；焦点逐字滑动 -->
      <div
        class="viewport {orientation}"
        class:chap-out={chapTransition === "out"}
        class:chap-in={chapTransition === "in"}
        bind:this={viewportEl}
        style="--read-size: {fontSize}px; --read-font: {FONT_CSS[fontKey]}"
      >
        {#each visible as { line, offset }}
          {#if offset === 0}
            <p class="flow-line focus" class:heading={line.isHeading} bind:this={focusLineEl}>
              <!-- v5：焦点滑行标记（40ms 平滑滑到下一个字/词，不再瞬跳）。 -->
              <span
                class="focus-marker"
                aria-hidden="true"
                style="transform: translate({marker.x}px, {marker.y}px); width: {marker.w}px; height: {marker.h}px;"
              ></span>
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
          <p class="muted">{$dict.chapterDone}</p>
        {/if}
        <!-- v3 §2：焦点行附近的极小字号段位标注（替代右下角专注浮块） -->
        <div class="focus-meta">
          <Icon name="focus" size={13} />
          <span>{$dict.paraPos(chapterParaPos.pos, chapterParaPos.total)}</span>
          <span class="focus-bar"><span style="width: {progressPct}%"></span></span>
          <span>{progressPct}%</span>
        </div>
      </div>

      <!-- v4.3 §2：读完一章——下一章卡片（3 秒后自动进，可取消） -->
      {#if nextOffer}
        <div class="bento next-card">
          <p class="sec-title">{$dict.nextChapter}{nextOffer.chapter.title}</p>
          {#if nextOffer.secsLeft !== null}
            <div class="count-bar"><span style="width: {(nextOffer.secsLeft / 3) * 100}%"></span></div>
            <p class="muted">{$dict.autoEnterIn(nextOffer.secsLeft.toFixed(1))}</p>
          {:else}
            <p class="muted">{$dict.autoNextOffNote}</p>
          {/if}
          <div class="row">
            <button class="primary" data-sfx="none" onclick={enterNextChapter}>{$dict.enterNext}</button>
            <button class="capsule" onclick={cancelNextOffer}>{$dict.stayChapter}</button>
          </div>
        </div>
      {:else if isChapterEnd && currentChapter}
        <div class="bento chapter-end">
          <p class="sec-title">{$dict.chapterSummary}{currentChapter.title}</p>
          <p class="muted">{$dict.chapterDonePara(chapterParaPos.total)}</p>
          <div class="row">
            <button class="capsule" onclick={() => openDrawer("nodes", currentChapter!.title)}>
              <Icon name="bookmark" size={15} /> {$dict.viewChapterNodes}
            </button>
            {#if isBookEnd}
              <button class="primary" onclick={() => jumpToPara(chapters2[0].start_para)}>{$dict.backFirstChapter}</button>
              <button class="capsule" onclick={() => goto("/")}>{$dict.backShelf2}</button>
            {:else if nextChapter}
              <button class="primary" data-sfx="none" onclick={() => enterChapter(nextChapter!)}>{$dict.nextChapterBtn(nextChapter.title)}</button>
            {/if}
          </div>
        </div>
      {/if}

      <div class="progress muted">
        <button class="step" onclick={() => step(-1)} aria-label={$dict.prevLine}><Icon name="chevron-left" size={18} /></button>
        {#if currentChapter}
          {currentChapter.title} · {$dict.progressLine(index + 1, totalLines, progressPct)}
        {:else}
          {$dict.progressLine(index + 1, totalLines, progressPct)}
        {/if}
        <button class="step" onclick={() => step(1)} aria-label={$dict.nextLine}><Icon name="chevron-right" size={18} /></button>
      </div>

      <!-- 控制条：展开态为 Bento 卡片；点其他区域后归位为一行最小控制条 -->
      {#if dockOpen}
        <section class="bento controls dock-anim">
          <div class="row play-row">
            <button
              class="play-main"
              onclick={() => setPlaying(!playing)}
              aria-label={playing ? $dict.pause : $dict.startFlow}
            >
              {#if playing}<Icon name="pause" size={20} />{:else}<Icon name="play" size={20} />{/if}
            </button>
            <label class="ctl grow">
              {$dict.speedWpm(speed.toFixed(1), wpmAtSpeed(DEFAULT_WPM, speed))}
              <Slider
                bind:value={speed}
                min={0.5}
                max={3}
                step={0.1}
                format={(v) => `${v.toFixed(1)}×`}
                label={$dict.speed}
                onchange={() => {
                  if (playing) restartLoop();
                  void saveProgress();
                }}
              />
            </label>
          </div>

          <div class="amb-block">
            <div class="chips" role="group" aria-label={$dict.ambienceAria}>
              {#each AMBIENCE_DEFS as d}
                <button
                  class="chip"
                  class:on={amb.isActive(d.id)}
                  onclick={() => toggleAmb(d.id)}
                  title={ambHint(d.id, $lang)}
                >
                  <Icon name={AMB_ICON[d.id]} size={15} />{ambLabel(d.id, $lang)}
                </button>
              {/each}
              <button class="chip" onclick={toggleMuteAll}>
                <Icon name="mute" size={15} />{ambMuted ? $dict.unmuteAll : $dict.muteAll}
              </button>
            </div>
            <p class="amb-note muted">{$dict.ambNote}</p>
            {#if Object.keys(ambActive).length > 0}
              <div class="vol-rows">
                {#each Object.entries(ambActive) as [id, vol]}
                  <label class="vol-row">
                    {ambLabel(id, $lang)}
                    <Slider
                      value={vol}
                      min={0}
                      max={0.5}
                      step={0.05}
                      format={(v) => `${Math.round((v / 0.5) * 100)}%`}
                      label={`${ambLabel(id, $lang)} ${$dict.volume}`}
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
              <Icon name="tts" size={16} /> {$dict.readAloud} {$dict.onOff(ttsOn)}
            </button>
            <!-- v4.3 §1：书签——当前段存一条，可写一句备注。 -->
            <button class="capsule" data-sfx="none" onclick={(e) => addBookmark(e.currentTarget)}>
              <Icon name="bookmark" size={16} /> {$dict.bookmarkBtn}
            </button>
            <div class="timer-cell">
              <button
                class="capsule"
                class:on={sleepTimer !== null}
                onclick={() => (timerPopOpen = !timerPopOpen)}
              >
                <Icon name="timer" size={16} /> {$dict.timer}{sleepTimer ? ` · ${sleepLeftText()}` : ""}
              </button>
            </div>
            <div class="font-cell">
              <button class="capsule" onclick={() => (fontPanelOpen = !fontPanelOpen)}>
                <Icon name="font" size={16} /> {$dict.font} · {fontLabel(fontKey, $lang)}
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
                        {fontLabel(f.key, $lang)}
                      </button>
                    {/each}
                  </div>
                  <label class="ctl">
                    {$dict.fontSize(fontSize)}
                    <Slider
                      bind:value={fontSize}
                      min={18}
                      max={30}
                      step={1}
                      format={(v) => `${v}px`}
                      label={$dict.fontSizeLabel}
                      onchange={rewrap}
                    />
                  </label>
                  <div class="lang-row">
                    <span class="muted">{$dict.readLang}</span>
                    {#each [["auto", $dict.ttsLangAuto], ["zh", $dict.ttsLangZh], ["en", $dict.ttsLangEn]] as [key, label]}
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
                    <p class="sec-title">{$dict.voiceTitle}</p>
                    <div class="lang-row">
                      <span class="muted">{$dict.voiceZh}</span>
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
                            {trialBusy === v.id ? $dict.trialBusyBtn : $dict.trialBtn}
                          </button>
                        </span>
                      {/each}
                      <button
                        class="capsule sm"
                        class:on={ttsVoiceZh === "system"}
                        onclick={() => setVoice("zh", "system")}
                      >
                        {$dict.systemVoice}
                      </button>
                    </div>
                    <div class="lang-row">
                      <span class="muted">{$dict.voiceEn}</span>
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
                            {trialBusy === v.id ? $dict.trialBusyBtn : $dict.trialBtn}
                          </button>
                        </span>
                      {/each}
                      <button
                        class="capsule sm"
                        class:on={ttsVoiceEn === "system"}
                        onclick={() => setVoice("en", "system")}
                      >
                        {$dict.systemVoice}
                      </button>
                    </div>
                    <p class="about-note">{$dict.voiceAbout}</p>
                  </div>
                  <div class="voice-sec">
                    <p class="sec-title">{$dict.nightTitle}</p>
                    <div class="lang-row">
                      <button class="capsule sm" class:on={night} onclick={toggleNight}>
                        <Icon name="night" size={14} /> {$dict.nightMode} {$dict.onOff(night)}
                      </button>
                      <button class="capsule sm" class:on={nightAuto} onclick={toggleNightAuto}>
                        {$dict.nightAutoBtn}
                      </button>
                    </div>
                    <p class="about-note">{$dict.nightAbout}</p>
                  </div>
                  <!-- v4.3 §2/§4：阅读设置——自动进章、悬浮球隐藏。 -->
                  <div class="voice-sec">
                    <p class="sec-title">{$dict.settingsTitle}</p>
                    <div class="lang-row">
                      <button class="capsule sm" class:on={autoNext} onclick={toggleAutoNext}>
                        {$dict.autoNextBtn(autoNext)}
                      </button>
                      <button class="capsule sm" class:on={orbHidden} onclick={() => setOrbHidden(!orbHidden)}>
                        {$dict.orbHideBtn(orbHidden)}
                      </button>
                    </div>
                    <!-- 界面语言切换（中文 / English，立即生效，与首页顶栏共用同一偏好）。 -->
                    <div class="lang-row">
                      <span class="muted">{$dict.langLabel}</span>
                      <button class="capsule sm" class:on={$lang === "zh"} onclick={() => setLang("zh")}>
                        中文
                      </button>
                      <button class="capsule sm" class:on={$lang === "en"} onclick={() => setLang("en")}>
                        English
                      </button>
                    </div>
                    <p class="about-note">{$dict.settingsAbout}</p>
                  </div>
                  <!-- v5：音效与触觉（总开关 / 音量 / 分项 / 触觉）。 -->
                  <div class="voice-sec">
                    <p class="sec-title">{$dict.soundTitle}</p>
                    <div class="lang-row">
                      <button
                        class="capsule sm"
                        class:on={sfxSettings.enabled}
                        onclick={() => setSfx({ enabled: !sfxSettings.enabled })}
                      >
                        {$dict.sfxMasterBtn(sfxSettings.enabled)}
                      </button>
                      <button
                        class="capsule sm"
                        class:on={sfxSettings.haptics}
                        onclick={() => setSfx({ haptics: !sfxSettings.haptics })}
                      >
                        {$dict.hapticBtn(sfxSettings.haptics)}
                      </button>
                    </div>
                    {#if sfxSettings.enabled}
                      <label class="ctl">
                        {$dict.sfxVolume(Math.round(sfxSettings.volume * 100))}
                        <Slider
                          value={sfxSettings.volume}
                          min={0}
                          max={1}
                          step={0.05}
                          format={(v) => `${Math.round(v * 100)}%`}
                          label={$dict.sfxVolumeLabel}
                          oninput={(v) => setSfx({ volume: v })}
                        />
                      </label>
                      <div class="lang-row">
                        <button class="capsule sm" class:on={sfxSettings.ops} onclick={() => setSfx({ ops: !sfxSettings.ops })}>
                          {$dict.sfxOps}
                        </button>
                        <button class="capsule sm" class:on={sfxSettings.chapter} onclick={() => setSfx({ chapter: !sfxSettings.chapter })}>
                          {$dict.sfxChapter}
                        </button>
                        <button class="capsule sm" class:on={sfxSettings.timer} onclick={() => setSfx({ timer: !sfxSettings.timer })}>
                          {$dict.sfxTimer}
                        </button>
                        <button class="capsule sm" class:on={sfxSettings.flow} onclick={() => setSfx({ flow: !sfxSettings.flow })}>
                          {$dict.sfxFlow}
                        </button>
                      </div>
                    {/if}
                    <p class="about-note">{$dict.sfxAbout}</p>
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
            aria-label={playing ? $dict.pause : $dict.startFlow}
          >
            {#if playing}<Icon name="pause" size={17} />{:else}<Icon name="play" size={17} />{/if}
          </button>
          <span class="dock-speed">{speed.toFixed(1)}× · {progressPct}%{#if sleepTimer} · {sleepLeftText()}{/if}</span>
          <button
            class="capsule sm"
            class:on={ttsOn}
            onclick={toggleTts}
            aria-label={$dict.readAloudToggle}
          >
            <Icon name="tts" size={15} />
          </button>
          <!-- v4.3 §5：收起态也留定时与夜间入口，常驻可见。 -->
          <button
            class="capsule sm"
            class:on={sleepTimer !== null}
            onclick={() => (timerPopOpen = !timerPopOpen)}
            aria-label={$dict.sleepTimerAria}
          >
            <Icon name="timer" size={15} />
          </button>
          <button
            class="capsule sm"
            class:on={night}
            onclick={toggleNight}
            aria-label={$dict.nightAria}
          >
            <Icon name="night" size={15} />
          </button>
          <button
            class="dock-expand"
            onclick={() => setDock(true)}
            aria-label={$dict.expandDock}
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
              {$dict.chaptersTab}
            </button>
            <button class:active={drawerTab === "nodes"} onclick={() => (drawerTab = "nodes")}>
              {$dict.nodesTab(nodeCount)}
            </button>
            <button class:active={drawerTab === "bookmarks"} onclick={() => (drawerTab = "bookmarks")}>
              {$dict.bookmarksTab(bookmarks.length)}
            </button>
          </div>
          <button class="capsule sm" onclick={() => (drawerOpen = false)}><Icon name="x" size={14} /> {$dict.close}</button>
        </div>
        {#if drawerTab === "chapters"}
          <ul class="chapter-list">
            {#each chapters2 as c}
              <li>
                <button
                  class="chapter-item"
                  class:current={currentChapter?.title === c.title}
                  class:lv1={c.level === 1}
                  data-sfx="none"
                  onclick={() => {
                    jumpToPara(c.start_para, true);
                    drawerOpen = false;
                  }}
                >
                  <span class="chapter-title">{c.title}</span>
                  <span class="muted">{$dict.chapterParas(c.end_para - c.start_para + 1)}</span>
                </button>
              </li>
            {/each}
            {#if chapters2.length === 0}
              <li class="muted">{$dict.noChapters}</li>
            {/if}
          </ul>
        {:else if drawerTab === "nodes"}
          <div class="node-tools">
            <button class="capsule sm" onclick={exportNodes}>
              <Icon name="download" size={14} /> {$dict.exportNodesBtn}
            </button>
            <button class="capsule sm" onclick={() => nodeFileInput?.click()}>
              <Icon name="upload" size={14} /> {$dict.importNodesBtn}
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
          <p class="about-note">{$dict.nodesAbout}</p>
          {#if nodeChapterFilter}
            <p class="filter-chip">
              {$dict.onlyChapter(nodeChapterFilter)}
              <button onclick={() => (nodeChapterFilter = null)}>{$dict.allChapters}</button>
            </p>
          {/if}
          <div class="node-list">
            {#each visibleNodes as g}
              <p class="node-group">{g.chapter}</p>
              {#each g.items as n}
                <div class="node-item">
                  <button
                    class="node-main"
                    data-sfx="jump-blip"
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
                        aria-label={$dict.renameNodeAria}
                      />
                    {:else}
                      <button
                        class="mini-op"
                        onclick={() => (renamingNode = n.id)}
                        aria-label={$dict.renameAria}
                      >
                        <Icon name="edit" size={14} />
                      </button>
                      <button
                        class="mini-op"
                        onclick={() => deleteNode(n.id)}
                        aria-label={$dict.deleteNodeAria}
                      >
                        <Icon name="x" size={14} />
                      </button>
                    {/if}
                  </span>
                </div>
              {/each}
            {/each}
            {#if visibleNodes.length === 0}
              <p class="muted">{$dict.noNodesChapter}</p>
            {/if}
            {#if deletedNodes.length > 0}
              <p class="node-group">{$dict.deletedGroup}</p>
              {#each deletedNodes as n}
                <div class="node-item deleted">
                  <span class="node-text">
                    <span class="node-title">{nodeNames[n.id] ?? n.title}</span>
                    <span class="muted node-summary">{n.summary}</span>
                  </span>
                  <button class="mini-op restore-op" onclick={() => restoreNode(n.id)} aria-label={$dict.restoreNodeAria}>
                    <Icon name="restore" size={14} /> {$dict.restore}
                  </button>
                </div>
              {/each}
            {/if}
          </div>
        {:else}
          <!-- v4.3 §1：书签列表——点一条跳转，左滑露出删除，备注可改。 -->
          <p class="about-note">{$dict.bookmarksAbout}</p>
          <div class="node-list">
            {#each bookmarks as b}
              <div class="bm-wrap">
                <button class="bm-del" onclick={() => deleteBookmark(b.id)}>{$dict.deleteWord}</button>
                <div
                  class="bm-item"
                  class:snap={bmDragId !== b.id}
                  style="transform: translateX({bmSwipe[b.id] ?? 0}px);"
                  onpointerdown={onBmPointerDown(b)}
                  role="group"
                  aria-label={$dict.bookmarkAria}
                >
                  <button class="node-main" data-sfx="jump-blip" onclick={() => jumpToBookmark(b)}>
                    <span class="node-kind"><Icon name="bookmark" size={13} /></span>
                    <span class="node-text">
                      <span class="node-title">{b.note || $dict.bookmarkDefault(b.para_index + 1)}</span>
                      <span class="muted node-summary">{formatRecency(b.created_at, $lang)} · {$dict.paraSingle(b.para_index + 1)}</span>
                    </span>
                  </button>
                  <span class="node-ops">
                    {#if renamingBm === b.id}
                      <input
                        class="rename-input"
                        value={b.note}
                        placeholder={$dict.bookmarkNotePlaceholder}
                        onchange={(e) => {
                          renameBookmark(b.id, e.currentTarget.value.trim());
                          renamingBm = null;
                        }}
                        onkeydown={(e) => {
                          if (e.key === "Enter") (e.currentTarget as HTMLInputElement).blur();
                          if (e.key === "Escape") renamingBm = null;
                        }}
                        aria-label={$dict.noteAria}
                      />
                    {:else}
                      <button
                        class="mini-op"
                        onclick={() => (renamingBm = b.id)}
                        aria-label={$dict.editNoteAria}
                      >
                        <Icon name="edit" size={14} />
                      </button>
                      <button
                        class="mini-op"
                        onclick={() => deleteBookmark(b.id)}
                        aria-label={$dict.deleteBookmarkAria}
                      >
                        <Icon name="x" size={14} />
                      </button>
                    {/if}
                  </span>
                </div>
              </div>
            {/each}
            {#if bookmarks.length === 0}
              <p class="muted">{$dict.noBookmarks}</p>
            {/if}
          </div>
        {/if}
      </aside>
    {/if}

    <!-- v4.3 §5：睡眠定时面板（固定悬浮层，顶栏/收起态的定时按钮都能点开）。 -->
    {#if timerPopOpen}
      <div class="timer-pop timer-pop-fixed">
        <p class="sec-title">{$dict.sleepTitle}</p>
        {#each [15, 30, 45, 60] as m}
          <button class="timer-opt" onclick={() => startSleepTimer(m)}>
            {$dict.sleepMinOpt(m)} {#if m === 15 || m === 30}<span class="timer-tag">{$dict.sleepCommon}</span>{/if}
          </button>
        {/each}
        <button class="timer-opt" onclick={startChapterTimer}>{$dict.sleepChapterOpt}</button>
        {#if sleepTimer}
          <button class="timer-opt danger" onclick={cancelSleepTimer}>{$dict.sleepCancel}</button>
        {/if}
      </div>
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

  /* 顶部轻量 toast：不遮挡操作区，2 秒消失 */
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
    animation: toast-in 250ms cubic-bezier(0.33, 1, 0.68, 1);
    white-space: nowrap;
    max-width: 90vw;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  @keyframes toast-in {
    from {
      opacity: 0;
      transform: translate(-50%, 12px);
    }
    to {
      opacity: 1;
      transform: translate(-50%, 0);
    }
  }

  /* v5：顶部 2px 阅读进度线（transform 过渡，不触发布局）。 */
  .read-progress {
    position: fixed;
    top: 0;
    left: 0;
    right: 0;
    height: 2px;
    z-index: 130;
    pointer-events: none;
  }

  .read-progress span {
    display: block;
    height: 100%;
    background: var(--accent);
    transform-origin: left center;
    transition: transform 250ms cubic-bezier(0.33, 1, 0.68, 1);
  }

  /* v5：睡眠定时到点，屏幕缓缓变暗 1.5s 后回亮。 */
  .sleep-dim {
    position: fixed;
    inset: 0;
    z-index: 125;
    background: #000;
    pointer-events: none;
    animation: sleep-dim 1600ms ease-out both;
  }

  @keyframes sleep-dim {
    0% {
      opacity: 0;
    }
    70% {
      opacity: 0.85;
    }
    100% {
      opacity: 0;
    }
  }

  /* v5：加载骨架——3 行呼吸式浅灰条，不转圈。 */
  .skeleton {
    display: flex;
    flex-direction: column;
    gap: 12px;
  }

  .sk-line {
    height: 14px;
    border-radius: 7px;
    background: var(--surface-2);
    animation: sk-breathe 600ms ease-in-out infinite alternate;
  }

  .sk-line:nth-child(2) {
    width: 86%;
    animation-delay: 100ms;
  }

  .sk-line:nth-child(3) {
    width: 64%;
    animation-delay: 200ms;
  }

  @keyframes sk-breathe {
    from {
      opacity: 0.45;
    }
    to {
      opacity: 1;
    }
  }

  /* v5：章节切换——旧章下沉淡出 200ms，新章从下方浮现 300ms。 */
  .viewport.chap-out {
    animation: chap-out 200ms cubic-bezier(0.32, 0, 0.67, 0) forwards;
  }

  .viewport.chap-in {
    animation: chap-in 300ms cubic-bezier(0.33, 1, 0.68, 1);
  }

  @keyframes chap-out {
    to {
      opacity: 0;
      transform: translateY(18px);
    }
  }

  @keyframes chap-in {
    from {
      opacity: 0;
      transform: translateY(20px);
    }
    to {
      opacity: 1;
      transform: translateY(0);
    }
  }

  /* v5：书签小圆点飞向进度入口。 */
  .fly-dot {
    position: fixed;
    width: 10px;
    height: 10px;
    border-radius: 50%;
    background: var(--accent);
    z-index: 140;
    pointer-events: none;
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
    /* v4.3 §3：英文 letter-spacing 归 0、word-spacing ≥ 0.25em，中文约 0.02em，行高 1.8。 */
    line-height: 1.8;
    letter-spacing: 0.02em;
    word-spacing: 0.25em;
    width: 100%;
    max-width: 720px;
    align-self: center;
  }

  /* 横屏：行宽上限 640px，控制条贴底不断行 */
  @media (orientation: landscape) {
    .viewport {
      max-width: 640px;
      padding: 24px 40px;
      line-height: 1.8;
      min-height: 40vh;
    }
    .reader-page {
      padding-top: 12px;
    }
  }

  .flow-line {
    margin: 10px 0;
    transition: opacity 250ms cubic-bezier(0.33, 1, 0.68, 1);
  }

  .flow-line.dim {
    opacity: 0.4;
  }

  .flow-line.focus {
    font-weight: 600;
    border-left: 3px solid var(--accent);
    padding-left: 12px;
    position: relative;
    animation: rise 250ms cubic-bezier(0.33, 1, 0.68, 1);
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
    color: #fff;
    border-radius: 4px;
    padding: 0 2px;
    margin: 0 -2px;
    position: relative;
    z-index: 1;
  }

  /* v5：焦点滑行标记——橙色圆角块在字/词之间 40ms 平滑滑动，不再瞬跳。 */
  .focus-marker {
    position: absolute;
    left: 0;
    top: 0;
    z-index: 0;
    border-radius: 4px;
    background: var(--accent);
    pointer-events: none;
    transition:
      transform 40ms linear,
      width 40ms linear,
      height 40ms linear;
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
      transform: translateY(8px);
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

  /* v3 §3：底部栏展开/收起的弹簧式滑动（300ms，轻微过冲） */
  .dock-anim {
    animation: dock-in 300ms cubic-bezier(0.34, 1.56, 0.64, 1);
  }

  @keyframes dock-in {
    from {
      opacity: 0;
      transform: translateY(24px) scale(0.98);
    }
    to {
      opacity: 1;
      transform: translateY(0) scale(1);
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
    background: var(--surface-1);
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
    background: var(--surface-1);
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
    background: var(--surface-1);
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
    background: var(--surface-1);
    color: var(--text);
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
    /* v4.3 §3：中文字距 0.02em、英文词距 0.25em，行首行尾留呼吸边距 + 渐隐。 */
    letter-spacing: 0.02em;
    word-spacing: 0.25em;
    padding: 0 20px;
    -webkit-mask-image: linear-gradient(to right, transparent, #000 28px, #000 calc(100% - 28px), transparent);
    mask-image: linear-gradient(to right, transparent, #000 28px, #000 calc(100% - 28px), transparent);
    text-align: left;
    touch-action: none;
    user-select: none;
    cursor: pointer;
  }

  /* v4.3 §3：空格用定宽占位，英文单词之间不再粘在一起。 */
  .tk-space {
    display: inline-block;
    width: 0.28em;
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
    left: 0;
    top: 0;
    z-index: 80;
    width: 40px;
    height: 40px;
    border-radius: 50%;
    /* v4.3 §4：默认半透明（约 60%），夜间用 surface-2 而非纯白。 */
    background: var(--surface-2);
    opacity: 0.6;
    border: 1px solid var(--surface-3);
    box-shadow: 0 4px 14px rgba(0, 0, 0, 0.1);
    color: var(--accent);
    padding: 0;
    display: flex;
    align-items: center;
    justify-content: center;
    touch-action: none;
    cursor: grab;
    transition: opacity 0.2s ease;
  }

  /* v4.3 §4：拖动时不透明、跟手无延迟；松手吸附时弹性缓动（v5：transform 位移）。 */
  .orb.dragging {
    opacity: 1;
    transition: none;
    cursor: grabbing;
  }

  .orb.snapping {
    transition:
      transform 300ms cubic-bezier(0.34, 1.56, 0.64, 1),
      opacity 0.2s ease;
  }

  /* v4.3 §4：焦点词滑到球附近时，球自动再淡一档（约 35%）。 */
  .orb.faded {
    opacity: 0.35;
  }

  /* v4.3 §4：悬浮球隐藏后，右边缘留一个小标签，点一下唤回。 */
  .orb-tab {
    position: fixed;
    z-index: 80;
    right: 0;
    top: 50%;
    transform: translateY(-50%);
    width: 18px;
    height: 64px;
    border-radius: 10px 0 0 10px;
    background: var(--surface-2);
    border: 1px solid var(--surface-3);
    border-right: none;
    color: var(--text-2);
    padding: 0;
    display: flex;
    align-items: center;
    justify-content: center;
    opacity: 0.7;
  }

  .orb-menu {
    position: fixed;
    z-index: 85;
    width: 170px;
    max-height: min(72vh, 420px);
    overflow-y: auto;
    background: var(--surface-1);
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
    background: var(--surface-1);
    border-radius: var(--radius-md);
    box-shadow: 0 8px 30px rgba(0, 0, 0, 0.12);
    padding: 12px;
    display: flex;
    flex-direction: column;
    gap: 6px;
  }

  /* v4.3 §5：固定悬浮层——顶栏/收起态的定时按钮点开时也看得见。 */
  .timer-pop-fixed {
    position: fixed;
    top: 64px;
    right: 12px;
    left: auto;
    bottom: auto;
    width: 220px;
  }

  .timer-tag {
    font-size: 11px;
    color: var(--accent-text);
    background: var(--accent-soft);
    border-radius: 999px;
    padding: 1px 6px;
    margin-left: 4px;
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

  /* v4.3 §1/§2：本章小结卡片、下一章卡片、倒计时条、节点筛选 chip、书签左滑。 */
  .next-card,
  .chapter-end {
    max-width: 720px;
    width: 100%;
    align-self: center;
    margin-top: 12px;
    display: flex;
    flex-direction: column;
    gap: 10px;
  }

  .next-card .row,
  .chapter-end .row {
    display: flex;
    gap: 8px;
    flex-wrap: wrap;
    align-items: center;
  }

  .count-bar {
    height: 6px;
    border-radius: 999px;
    background: var(--surface-2);
    overflow: hidden;
  }

  .count-bar span {
    display: block;
    height: 100%;
    background: var(--accent);
    transition: width 0.1s linear;
  }

  .filter-chip {
    font-size: 13px;
    color: var(--accent-text);
    background: var(--accent-soft);
    border-radius: 999px;
    padding: 6px 10px;
    margin: 0 0 8px;
    display: flex;
    align-items: center;
    gap: 8px;
    width: fit-content;
  }

  .filter-chip button {
    background: none;
    color: var(--accent-text);
    font-size: 13px;
    padding: 0;
  }

  .bm-wrap {
    position: relative;
    border-radius: var(--radius-sm);
    overflow: hidden;
  }

  .bm-del {
    position: absolute;
    right: 0;
    top: 0;
    bottom: 0;
    width: 72px;
    background: #c2410c;
    color: #fff;
    border-radius: 0 var(--radius-sm) var(--radius-sm) 0;
    font-size: 14px;
  }

  .bm-item {
    position: relative;
    z-index: 1;
    background: var(--surface-1);
    border-radius: var(--radius-sm);
    display: flex;
    align-items: center;
    gap: 4px;
    padding: 2px 4px 2px 10px;
    touch-action: pan-y;
  }

  .bm-item.snap {
    transition: transform 0.15s ease;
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

  /* v5：系统“减弱动态效果”时，动效退化为 100ms 或直接切换。 */
  @media (prefers-reduced-motion: reduce) {
    .toast,
    .flow-line.focus,
    .dock-anim,
    .viewport.chap-in,
    .viewport.chap-out {
      animation-duration: 100ms !important;
    }
    .focus-marker,
    .read-progress span,
    .min-strip {
      transition: none !important;
    }
    .sk-line {
      animation: none;
    }
    .orb.snapping {
      transition: opacity 0.2s ease;
    }
  }
</style>
