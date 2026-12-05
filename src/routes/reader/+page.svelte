<script lang="ts">
  import { invoke } from "@tauri-apps/api/core";
  import { goto } from "$app/navigation";
  import { page } from "$app/stores";
  import { onDestroy, onMount } from "svelte";
  import { currentBook, currentDoc } from "$lib/store";
  import {
    buildCharStream,
    charDelayMs,
    createMeasurer,
    DEFAULT_WPM,
    lineDurationSecs,
    nextReadable,
    wrapDocument,
    wpmAtSpeed,
    type CharStream,
  } from "$lib/reader";
  import { AMBIENCE_DEFS, AmbienceMixer, type AmbienceId } from "$lib/ambience";
  import { ReaderTts } from "$lib/tts";
  import type { FlowDocument, ReaderLine, ReviewNode } from "$lib/types";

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
  let loading = $state(true);
  let error = $state("");
  let ttsHint = $state("");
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

  // v2 §3：专注浮块（可拖动）
  let floatPos = $state({ x: 0, y: 0 });
  let floatPlaced = $state(false);

  // v2 §4：简约模式
  let minimal = $state(false);
  let minPlaying = $state(false);
  let charStream: CharStream | null = $state(null);
  let charIndex = $state(0);
  let wasPlaying = $state(false);
  let orbPos = $state({ x: 0, y: 0 });
  let orbPlaced = $state(false);
  let orbMenuOpen = $state(false);

  let timer: ReturnType<typeof setTimeout> | null = null;
  let charTimer: ReturnType<typeof setTimeout> | null = null;
  const tts = new ReaderTts(() => {
    // 语音列表异步加载完成后再提示一次（若仍无中文语音）。
    if (ttsOn && !tts.hasVoice("zh")) {
      ttsHint = "本机无中文语音，将用默认语音朗读；可在系统设置里安装中文语音。";
    }
  });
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

  // 当前章节（level ≤ 2 的最近一章）与章内段号。
  // 注：doc 在顶层被 TS 收窄为 null，用 as 取回声明类型。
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

  // 简约模式：焦点字前后窗口。
  const minWindow = $derived.by(() => {
    if (!charStream) return { before: "", focus: "", after: "" };
    const t = charStream.text;
    const i = Math.min(Math.max(0, charIndex), Math.max(0, t.length - 1));
    return {
      before: t.slice(Math.max(0, i - 14), i),
      focus: t[i] ?? "",
      after: t.slice(i + 1, i + 25),
    };
  });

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

  function onResize() {
    updateOrientation();
    if (resizeTimer) clearTimeout(resizeTimer);
    resizeTimer = setTimeout(rewrap, 200);
  }

  // ---------- 播放控制 ----------
  function clearTimer() {
    if (timer) {
      clearTimeout(timer);
      timer = null;
    }
  }

  async function saveProgress() {
    try {
      await invoke("save_progress", {
        progress: {
          book_id: bookId,
          line_index: index,
          speed,
          ambience: amb.getState(),
          updated_at: Math.floor(Date.now() / 1000),
        },
      });
    } catch {
      /* 网页预览模式下后端不可用，忽略 */
    }
  }

  function speakCurrent() {
    if (!ttsOn || !tts.supported) return;
    const line = lines[index];
    if (!line || line.text.trim() === "") return;
    const res = tts.speak(line.text, speed);
    if (!res.ok) {
      ttsHint = "朗读启动失败，请确认浏览器允许音频播放后重试。";
    } else if (res.fallback && res.lang === "zh") {
      ttsHint = "本机无中文语音，将用默认语音朗读；可在系统设置里安装中文语音。";
    } else {
      ttsHint = "";
    }
  }

  function scheduleNext() {
    clearTimer();
    if (!playing) return;
    const line = lines[index];
    if (!line) {
      setPlaying(false);
      return;
    }
    const extra = line.isHeading ? 0.5 : 0;
    const ms = (lineDurationSecs(line.text, DEFAULT_WPM, speed) + extra) * 1000;
    timer = setTimeout(() => {
      const ni = nextReadable(lines, index + 1);
      if (ni < 0) {
        setPlaying(false);
        return;
      }
      index = ni;
      speakCurrent();
      void saveProgress();
      scheduleNext();
    }, ms);
  }

  function setPlaying(v: boolean) {
    playing = v;
    clearTimer();
    if (v) {
      // 恢复上次会话的氛围音（需用户手势，播放键点按正好满足）。
      if (amb.rememberedIds.length > 0 && amb.activeIds.length === 0) {
        amb.startAll();
        ambActive = Object.fromEntries(
          amb.activeIds.map((id) => [id, amb.volumeOf(id)]),
        );
      }
      const ni = nextReadable(lines, index);
      if (ni < 0) {
        playing = false;
        return;
      }
      index = ni;
      speakCurrent();
      scheduleNext();
    } else {
      tts.stop();
      void saveProgress();
    }
  }

  function step(delta: number) {
    const target = delta > 0 ? nextReadable(lines, index + 1) : index - 1;
    if (target >= 0 && target < lines.length) {
      index = target;
      if (playing) {
        speakCurrent();
        scheduleNext();
      }
      void saveProgress();
    }
  }

  function jumpToPara(paraIndex: number) {
    const li = lines.findIndex(
      (l) => l.paraIndex >= paraIndex && l.text.trim() !== "",
    );
    if (li >= 0) {
      index = li;
      if (playing) {
        speakCurrent();
        scheduleNext();
      }
      void saveProgress();
    }
  }

  // ---------- 氛围音（v2 §1） ----------
  function toggleAmb(id: AmbienceId) {
    const label = AMBIENCE_DEFS.find((d) => d.id === id)?.label ?? id;
    if (amb.isActive(id)) {
      amb.stop(id);
      const next = { ...ambActive };
      delete next[id];
      ambActive = next;
      showToast(`${label}已关闭`);
    } else {
      const ok = amb.start(id);
      if (ok) {
        ambActive = { ...ambActive, [id]: amb.volumeOf(id) };
        showToast(`${label}已打开`);
      } else {
        showToast("氛围音启动失败：当前环境不支持音频");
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

  // ---------- 朗读开关与语言偏好 ----------
  function toggleTts() {
    ttsOn = !ttsOn;
    if (!ttsOn) {
      tts.stop();
      ttsHint = "";
    } else {
      speakCurrent();
      if (!tts.supported) ttsHint = "当前环境不支持朗读，已切换为纯流动阅读。";
    }
  }

  function setTtsLang(pref: "auto" | "zh" | "en") {
    ttsLangPref = pref;
    tts.langPref = pref;
    if (playing) speakCurrent();
  }

  // ---------- 简约模式（v2 §4） ----------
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
    wasPlaying = playing;
    if (playing) setPlaying(false);
    minimal = true;
    minPlaying = wasPlaying;
    orbMenuOpen = false;
    if (minPlaying) scheduleChar();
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
    charTimer = setTimeout(() => {
      charIndex = Math.min(charIndex + 1, charStream!.text.length - 1);
      scheduleChar();
    }, delay);
  }

  function setMinPlaying(v: boolean) {
    minPlaying = v;
    clearCharTimer();
    if (v) scheduleChar();
  }

  function exitMinimal() {
    clearCharTimer();
    minPlaying = false;
    minimal = false;
    orbMenuOpen = false;
    if (charStream) {
      const para = charStream.paraOf[Math.min(charIndex, charStream.paraOf.length - 1)] ?? currentPara;
      jumpToPara(para);
    }
    if (wasPlaying) setPlaying(true);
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

  // 专注浮块拖动：记录起点位置，移动时改 left/top。
  let floatStart = { x: 0, y: 0, left: 0, top: 0 };
  function onFloatPointerDown(e: PointerEvent) {
    if ((e.target as HTMLElement).closest("button")) return;
    floatStart = { x: e.clientX, y: e.clientY, left: floatPos.x, top: floatPos.y };
    dragHandler(
      (dx, dy) => {
        floatPos = {
          x: Math.min(Math.max(0, floatStart.left + dx), window.innerWidth - 230),
          y: Math.min(Math.max(0, floatStart.top + dy), window.innerHeight - 110),
        };
      },
      () => {},
    )(e);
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

  // 简约文字区：点按暂停/继续，横滑快进。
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
      },
    )(e);
  }

  // ---------- 加载 ----------
  onMount(async () => {
    bookId = $page.url.searchParams.get("book") ?? "politics-2027";
    updateOrientation();
    window.addEventListener("resize", onResize);
    try {
      const savedFont = localStorage.getItem(FONT_PREF_KEY);
      if (savedFont && FONT_CSS[savedFont]) fontKey = savedFont;
    } catch {
      /* 忽略 */
    }
    if (!tts.supported) {
      ttsHint = "当前环境不支持朗读，已切换为纯流动阅读。";
      ttsOn = false;
    }
    try {
      const [loadedDoc, saved] = await Promise.all([
        invoke<FlowDocument>("load_document", { source: bookId }),
        invoke<{ line_index: number; speed: number; ambience?: { sounds: { id: string; vol: number }[]; muted: boolean } } | null>("load_progress", {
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
    // 浮块与悬浮球默认位置（右下角）。
    floatPos = { x: Math.max(8, window.innerWidth - 240), y: Math.max(8, window.innerHeight - 210) };
    floatPlaced = true;
    orbPos = { x: Math.max(8, window.innerWidth - 56), y: Math.max(8, window.innerHeight - 180) };
    orbPlaced = true;
  });

  onDestroy(() => {
    clearTimer();
    clearCharTimer();
    tts.stop();
    amb.stopAll();
    window.removeEventListener("resize", onResize);
    void saveProgress();
  });
</script>

<main class="reader-page">
  {#if toastMsg}
    {#key toastKey}
      <div class="toast">{toastMsg}</div>
    {/key}
  {/if}

  {#if minimal && charStream}
    <!-- 简约模式：只留文字 + 边缘悬浮球 -->
    <div
      class="minimal-view"
      style="--read-size: {fontSize + 4}px; --read-font: {FONT_CSS[fontKey]}"
      onpointerdown={onTickerPointerDown}
      role="button"
      tabindex="0"
      aria-label="简约阅读：点按暂停或继续，横滑快进"
    >
      <div class="ticker">
        <span class="tk-before">{minWindow.before}</span><span class="tk-focus">{minWindow.focus}</span><span class="tk-after">{minWindow.after}</span>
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
        ●
      </button>
      {#if orbMenuOpen}
        <div
          class="orb-menu"
          style="left: {Math.min(orbPos.x, window.innerWidth - 180)}px; top: {Math.max(8, orbPos.y - 150)}px;"
        >
          <button class="capsule" onclick={() => setMinPlaying(!minPlaying)}>
            {minPlaying ? "暂停" : "继续"}
          </button>
          <div class="orb-speed">
            <button class="capsule" onclick={() => (speed = Math.max(0.5, +(speed - 0.1).toFixed(1)))}>−</button>
            <span>{speed.toFixed(1)}×</span>
            <button class="capsule" onclick={() => (speed = Math.min(3, +(speed + 0.1).toFixed(1)))}>＋</button>
          </div>
          <button class="capsule" onclick={exitMinimal}>退出简约</button>
        </div>
      {/if}
    {/if}
  {:else}
    <header class="topbar">
      <button class="back" onclick={() => goto("/")}>‹ 书架</button>
      <div class="title">{bookTitle || "FlowReader"}</div>
      <div class="top-actions">
        <button class="capsule sm" onclick={() => (drawerOpen = true)}>目录</button>
        <button class="capsule sm" onclick={enterMinimal}>简约</button>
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
      {#if ttsHint}
        <p class="hint">{ttsHint}</p>
      {/if}

      <!-- 流动阅读区：焦点行居中偏上，上下各两行渐隐 -->
      <div
        class="viewport {orientation}"
        bind:this={viewportEl}
        style="--read-size: {fontSize}px; --read-font: {FONT_CSS[fontKey]}"
      >
        {#each visible as { line, offset }}
          <p
            class="flow-line"
            class:focus={offset === 0}
            class:heading={line.isHeading}
            class:dim={offset !== 0}
          >
            {line.text}
          </p>
        {/each}
        {#if !focusLine}
          <p class="muted">已读完本章内容。</p>
        {/if}
      </div>

      <div class="progress muted">
        <button class="step" onclick={() => step(-1)} aria-label="上一行">‹</button>
        {#if currentChapter}
          {currentChapter.title} · 第 {index + 1} / {totalLines} 行 · {progressPct}%
        {:else}
          第 {index + 1} / {totalLines} 行 · {progressPct}%
        {/if}
        <button class="step" onclick={() => step(1)} aria-label="下一行">›</button>
      </div>

      <!-- 控制条：Bento 卡片（v2 §2：≤5 组控件） -->
      <section class="bento controls">
        <div class="row play-row">
          <button
            class="play-main"
            onclick={() => setPlaying(!playing)}
            aria-label={playing ? "暂停" : "开始浮现"}
          >
            {playing ? "❚❚" : "▶"}
          </button>
          <label class="ctl grow">
            倍速 {speed.toFixed(1)}× · 约 {wpmAtSpeed(DEFAULT_WPM, speed)} 字/分钟
            <input
              type="range"
              min="0.5"
              max="3"
              step="0.1"
              bind:value={speed}
              onchange={() => {
                if (playing) scheduleNext();
                void saveProgress();
              }}
              aria-label="倍速"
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
                <span class="dot" class:lit={amb.isActive(d.id)}></span>{d.label}
              </button>
            {/each}
            <button class="chip" onclick={toggleMuteAll}>
              {ambMuted ? "取消静音" : "全部静音"}
            </button>
          </div>
          {#if Object.keys(ambActive).length > 0}
            <div class="vol-rows">
              {#each Object.entries(ambActive) as [id, vol]}
                <label class="vol-row">
                  {AMBIENCE_DEFS.find((d) => d.id === id)?.label ?? id}
                  <input
                    type="range"
                    min="0"
                    max="0.5"
                    step="0.05"
                    value={vol}
                    oninput={(e) => setAmbVol(id as AmbienceId, +e.currentTarget.value)}
                    aria-label="{AMBIENCE_DEFS.find((d) => d.id === id)?.label ?? id}音量"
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
            disabled={!tts.supported}
          >
            朗读 {ttsOn ? "· 开" : "· 关"}
          </button>
          <div class="font-cell">
            <button class="capsule" onclick={() => (fontPanelOpen = !fontPanelOpen)}>
              字体 · {FONT_LABEL[fontKey] ?? "宋体"}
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
                  <input
                    type="range"
                    min="18"
                    max="30"
                    step="1"
                    bind:value={fontSize}
                    onchange={rewrap}
                    aria-label="字号"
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
              </div>
            {/if}
          </div>
        </div>
      </section>
    {/if}

    <!-- 专注浮块：朗读模式时显示，可拖动 -->
    {#if ttsOn && playing && floatPlaced && !loading && !error}
      <div
        class="float-card"
        style="left: {floatPos.x}px; top: {floatPos.y}px;"
        onpointerdown={onFloatPointerDown}
        role="group"
        aria-label="专注浮块：显示当前朗读位置，可拖动"
      >
        <div class="float-title">{currentChapter?.title ?? bookTitle}</div>
        <div class="float-sub">
          第 {chapterParaPos.pos} / {chapterParaPos.total} 段 · {progressPct}%
        </div>
        <div class="float-bar"><span style="width: {progressPct}%"></span></div>
        <button
          class="capsule sm float-btn"
          onclick={() => setPlaying(false)}
          aria-label="暂停朗读"
        >
          ❚❚ 暂停
        </button>
      </div>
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
          <button class="capsule sm" onclick={() => (drawerOpen = false)}>关闭</button>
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
                    <span class="node-kind">{n.kind === "table" ? "表" : "图"}</span>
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
                          if (v) nodeNames = { ...nodeNames, [n.id]: v };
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
                        ✎
                      </button>
                      <button
                        class="mini-op"
                        onclick={() => (nodeDeleted = [...nodeDeleted, n.id])}
                        aria-label="删除节点"
                      >
                        ×
                      </button>
                    {/if}
                  </span>
                </div>
              {/each}
            {/each}
            {#if visibleNodes.length === 0}
              <p class="muted">本章没有检测到图表。</p>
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
    font-size: 16px;
    line-height: 1;
    color: var(--text-2);
  }

  .controls {
    display: flex;
    flex-direction: column;
    gap: 12px;
    margin-top: 8px;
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
    font-size: 18px;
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

  input[type="range"] {
    width: 100%;
    accent-color: var(--accent);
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

  .chip .dot {
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background: var(--text-3);
  }

  .chip .dot.lit {
    background: var(--accent);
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
  }

  .status {
    text-align: center;
    padding: 32px;
  }

  /* 专注浮块 */
  .float-card {
    position: fixed;
    z-index: 70;
    width: 224px;
    background: rgba(255, 255, 255, 0.94);
    border-radius: var(--radius-md);
    box-shadow: 0 8px 28px rgba(0, 0, 0, 0.12);
    padding: 12px 14px;
    display: flex;
    flex-direction: column;
    gap: 6px;
    cursor: grab;
    touch-action: none;
    user-select: none;
  }

  .float-card:active {
    cursor: grabbing;
  }

  .float-title {
    font-size: 14px;
    font-weight: 700;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .float-sub {
    font-size: 12px;
    color: var(--text-2);
  }

  .float-bar {
    height: 3px;
    background: var(--surface-3);
    border-radius: 2px;
    overflow: hidden;
  }

  .float-bar span {
    display: block;
    height: 100%;
    background: var(--accent);
    transition: width 0.3s ease;
  }

  .float-btn {
    align-self: flex-start;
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
    font-size: 12px;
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
    font-size: 14px;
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

  /* 简约模式 */
  .minimal-view {
    flex: 1;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 24px;
    min-height: 80vh;
    touch-action: none;
    user-select: none;
    cursor: pointer;
    padding: 0 12px;
  }

  .ticker {
    width: 100%;
    max-width: 720px;
    white-space: nowrap;
    overflow: hidden;
    font-family: var(--read-font);
    font-size: var(--read-size);
    line-height: 1.8;
    text-align: center;
  }

  .tk-before {
    color: var(--text-3);
  }

  .tk-focus {
    color: var(--accent-text);
    font-weight: 700;
  }

  .tk-after {
    color: var(--text-2);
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
    font-size: 10px;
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
</style>
