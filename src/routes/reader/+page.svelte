<script lang="ts">
  import { invoke } from "@tauri-apps/api/core";
  import { goto } from "$app/navigation";
  import { page } from "$app/stores";
  import { onDestroy, onMount } from "svelte";
  import { currentBook, currentDoc } from "$lib/store";
  import {
    createMeasurer,
    DEFAULT_WPM,
    lineDurationSecs,
    nextReadable,
    wrapDocument,
    wpmAtSpeed,
  } from "$lib/reader";
  import { NoisePlayer } from "$lib/noise";
  import { ReaderTts } from "$lib/tts";
  import type { FlowDocument, ReaderLine } from "$lib/types";

  // ---------- 字体选项（M1：至少 3 个系统字体 + 字号调节） ----------
  const FONTS = [
    { key: "default", label: "系统默认", family: "var(--font-sans)" },
    { key: "song", label: "宋体", family: '"Noto Serif SC", "Songti SC", serif' },
    { key: "hei", label: "黑体", family: '"PingFang SC", "Microsoft YaHei", "Noto Sans SC", sans-serif' },
    { key: "kai", label: "楷体", family: '"Kaiti SC", "KaiTi", "STKaiti", serif' },
  ];
  const FONT_CSS: Record<string, string> = Object.fromEntries(
    FONTS.map((f) => [f.key, f.family]),
  );

  // ---------- 状态 ----------
  let doc: FlowDocument | null = null;
  let lines: ReaderLine[] = [];
  let index = $state(0);
  let playing = $state(false);
  let speed = $state(1.2);
  let fontKey = $state("song");
  let fontSize = $state(22);
  let noiseOn = $state(false);
  let noiseVol = $state(0.15);
  let ttsOn = $state(true);
  let loading = $state(true);
  let error = $state("");
  let ttsHint = $state("");
  let orientation = $state<"portrait" | "landscape">("portrait");
  let bookId = $state("politics-2027");
  let bookTitle = $state("");

  let timer: ReturnType<typeof setTimeout> | null = null;
  const noise = new NoisePlayer();
  const tts = new ReaderTts();
  let viewportEl: HTMLDivElement | null = $state(null);
  let resizeTimer: ReturnType<typeof setTimeout> | null = null;

  const totalLines = $derived(lines.length);
  const progressPct = $derived(
    totalLines > 0 ? Math.round(((index + 1) / totalLines) * 100) : 0,
  );
  const focusLine = $derived(lines[index]);
  const visible = $derived.by(() => {
    const out: { line: ReaderLine; offset: number }[] = [];
    for (let off = -2; off <= 2; off++) {
      const i = index + off;
      if (i >= 0 && i < lines.length) out.push({ line: lines[i], offset: off });
    }
    return out;
  });

  // ---------- 切行（按实测宽度；字体/字号/方向变化时重切，保持当前段落位置） ----------
  function rewrap() {
    if (!doc || !viewportEl) return;
    const keep = lines[index];
    const width = Math.max(200, viewportEl.clientWidth - 8);
    const measure = createMeasurer(fontSize, FONT_CSS[fontKey] ?? FONT_CSS.default);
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
    if (line && line.text.trim() !== "") tts.speak(line.text, speed);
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

  function toggleNoise() {
    noiseOn = !noiseOn;
    if (noiseOn) noise.start("rain");
    else noise.stop();
  }

  // ---------- 加载 ----------
  onMount(async () => {
    bookId = $page.url.searchParams.get("book") ?? "politics-2027";
    updateOrientation();
    window.addEventListener("resize", onResize);
    if (!tts.supported) {
      ttsHint = "当前环境不支持朗读，已切换为纯流动阅读。";
      ttsOn = false;
    }
    try {
      const [loadedDoc, saved] = await Promise.all([
        invoke<FlowDocument>("load_document", { source: bookId }),
        invoke<{ line_index: number; speed: number } | null>("load_progress", {
          bookId,
        }).catch(() => null),
      ]);
      doc = loadedDoc;
      bookTitle = loadedDoc.title;
      currentDoc.set(loadedDoc);
      if (saved) {
        index = Math.min(saved.line_index, 100000);
        speed = saved.speed || 1.2;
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
  });

  onDestroy(() => {
    clearTimer();
    tts.stop();
    noise.stop();
    window.removeEventListener("resize", onResize);
    void saveProgress();
  });
</script>

<main class="reader-page">
  <header class="topbar">
    <button class="back" onclick={() => goto("/")}>‹ 书架</button>
    <div class="title">{bookTitle || "FlowReader"}</div>
    <div class="orient muted">
      {orientation === "landscape" ? "横屏 · 宽版式" : "竖屏 · 单栏"}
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
      第 {index + 1} / {totalLines} 行 · {progressPct}%
    </div>

    <!-- 控制条：Bento 卡片 -->
    <section class="bento controls">
      <div class="row">
        <button onclick={() => step(-1)}>‹ 上一行</button>
        <button class="primary" onclick={() => setPlaying(!playing)}>
          {playing ? "暂停" : "开始浮现"}
        </button>
        <button onclick={() => step(1)}>下一行 ›</button>
      </div>

      <label class="ctl">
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

      <div class="row">
        <label class="ctl grow">
          字体
          <select bind:value={fontKey} onchange={rewrap}>
            {#each FONTS as f}
              <option value={f.key}>{f.label}</option>
            {/each}
          </select>
        </label>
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
      </div>

      <div class="row">
        <button onclick={toggleNoise} class:is-active={noiseOn}>
          白噪音（雨声）{noiseOn ? " · 开" : ""}
        </button>
        <input
          class="vol"
          type="range"
          min="0"
          max="0.5"
          step="0.05"
          bind:value={noiseVol}
          onchange={() => noise.setVolume(noiseVol)}
          aria-label="白噪音音量"
          disabled={!noiseOn}
        />
        <button
          onclick={() => {
            ttsOn = !ttsOn;
            if (!ttsOn) tts.stop();
            else speakCurrent();
          }}
          disabled={!tts.supported}
        >
          朗读 {ttsOn ? "· 开" : "· 关"}
        </button>
      </div>
    </section>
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
    align-items: baseline;
    gap: 12px;
    padding: 4px 4px 16px;
  }

  .title {
    font-weight: 700;
    font-size: 16px;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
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
  }

  .viewport.landscape {
    padding: 24px 48px;
    line-height: 2.1;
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
    text-align: center;
    padding: 12px 0 4px;
  }

  .controls {
    display: flex;
    flex-direction: column;
    gap: 14px;
    margin-top: 8px;
  }

  .row {
    display: flex;
    gap: 8px;
    align-items: center;
    flex-wrap: wrap;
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

  select {
    font: inherit;
    border: none;
    background: var(--surface-2);
    border-radius: var(--radius-sm);
    padding: 8px 12px;
    color: var(--text);
  }

  input[type="range"] {
    width: 100%;
    accent-color: var(--accent);
  }

  input.vol {
    flex: 1;
    min-width: 80px;
  }

  .status {
    text-align: center;
    padding: 32px;
  }
</style>
