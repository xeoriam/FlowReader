<script lang="ts">
  import { invoke } from "@tauri-apps/api/core";
  import { goto } from "$app/navigation";
  import { onMount } from "svelte";
  import { createMeasurer, formatRecency, wrapDocument } from "$lib/reader";
  import { readCachedProgress } from "$lib/progressStore";
  import { applyNightTheme, resolveNight, setNightManual } from "$lib/night";
  import { currentBook, currentDoc } from "$lib/store";
  import { dict, fontLabel, lang, setLang, t } from "$lib/i18n";
  import Icon from "$lib/Icon.svelte";
  import type { BookInfo, Chapter, FlowDocument, HistoryEntry, Progress } from "$lib/types";

  // M0：验证前后端是否调通（后端 greet 命令）
  let backend = $state(t().backendConnecting);
  let book: BookInfo | null = $state(null);
  let progressPct = $state(0);
  let progressLine = $state(0);
  let totalLines = $state(0);

  let speed = $state(1.2);
  let noise = $state(true);
  let fontKey = $state("song");
  const HOME_FONTS = ["song", "hei", "kai", "yuan"];

  // v4.3 §1：阅读记录（最近读过的章节，点一条回到当时位置继续读）。
  let historyItems = $state<
  { chapter: string; para_index: number; para_pos: number; line_index: number; updated_at: number; para_total: number }[]
>([]);
  // v4.3 §5：夜间模式入口（首页也能切换）。
  let night = $state(false);
  // v5：Bento 卡片首次进入时依次上升淡入（每个会话只做一次）。
  let intro = $state(false);

  function toggleNightHome() {
    night = setNightManual(!night);
  }

  onMount(async () => {
    // v5：卡片入场动效只在本次会话第一次打开首页时播放。
    try {
      if (sessionStorage.getItem("flowreader-intro") !== "1") {
        intro = true;
        sessionStorage.setItem("flowreader-intro", "1");
        setTimeout(() => (intro = false), 1200);
      }
    } catch {
      /* 忽略 */
    }
    // v4.3 §5：夜间模式偏好（手动优先，自动按时间）。
    night = resolveNight();
    applyNightTheme();
    try {
      const saved = localStorage.getItem("flowreader-font");
      if (saved && HOME_FONTS.includes(saved)) fontKey = saved;
    } catch {
      /* 忽略 */
    }
    try {
      backend = await invoke("greet", { name: "FlowReader" });
    } catch {
      backend = t().backendOffline;
    }
    try {
      const books = await invoke<BookInfo[]>("list_library");
      book = books[0] ?? null;
      if (book) {
        currentBook.set(book);
        const savedRaw = await invoke<Progress | null>("load_progress", {
          bookId: book.id,
        }).catch(() => null);
        // v4.3 §1：后端无进度时用本地缓存兜底（网页预览模式）。
        const saved = savedRaw ?? readCachedProgress(book.id);
        const doc = (await invoke("load_document", { source: book.id })) as FlowDocument;
        currentDoc.set(doc as never);
        const measure = createMeasurer(22, '"Noto Serif SC", "Songti SC", serif');
        const lines = wrapDocument(doc as never, measure, 640);
        totalLines = lines.length;
        if (saved) {
          progressLine = saved.line_index;
          speed = saved.speed || 1.2;
          progressPct = Math.round(((saved.line_index + 1) / Math.max(1, totalLines)) * 100);
        }
        // v4.3 §1：阅读记录——后端/缓存的 history，没有时用当前进度拼一条。
        const chapterOf = (para: number): Chapter | null => {
          let cur: Chapter | null = null;
          for (const c of doc.chapters ?? []) {
            if (c.start_para <= para) cur = c;
            else break;
          }
          return cur;
        };
        const toItem = (h: HistoryEntry) => {
          const ch = chapterOf(h.para_index);
          return {
            chapter: h.chapter,
            para_index: h.para_index,
            para_pos: ch ? h.para_index - ch.start_para + 1 : h.para_index + 1,
            line_index: h.line_index,
            updated_at: h.updated_at,
            para_total: ch ? ch.end_para - ch.start_para + 1 : 0,
          };
        };
        if (saved?.history && saved.history.length > 0) {
          historyItems = saved.history.map(toItem);
        } else if (saved) {
          const ch = chapterOf(saved.line_index >= 0 ? (lines[saved.line_index]?.paraIndex ?? 0) : 0);
          const para = lines[saved.line_index]?.paraIndex ?? 0;
          historyItems = [
            {
              chapter: ch?.title ?? t().continueFallback,
              para_index: para,
              para_pos: ch ? para - ch.start_para + 1 : para + 1,
              line_index: saved.line_index,
              updated_at: saved.updated_at,
              para_total: ch ? ch.end_para - ch.start_para + 1 : 0,
            },
          ];
        }
      }
    } catch {
      /* 网页预览模式：没有后端时首页仍可展示骨架 */
    }
  });

  function openReader() {
    if (!book) return; // 样书已下架：书架为空时不进阅读页。
    void goto("/reader?book=politics-2027");
  }

  function continueFrom(item: { para_index: number }) {
    void goto(`/reader?book=politics-2027&para=${item.para_index}`);
  }
</script>

<main class="page">
  <header class="topbar">
    <div class="brand"><span class="dot-active"></span> FlowReader</div>
    <div class="topbar-right">
      <span class="topbar-sub">{$dict.todayGoal}</span>
      <!-- v4.3 §5：夜间模式入口（首页也能切换）。 -->
      <button class="night-btn" class:on={night} onclick={toggleNightHome} aria-label={$dict.night}>
        <Icon name="night" size={15} /> {$dict.night}
      </button>
      <!-- 界面语言切换（中文 / English，立即生效，偏好存 localStorage）。 -->
      <div class="lang-switch" role="group" aria-label={$dict.langLabel}>
        <button class:on={$lang === "zh"} onclick={() => setLang("zh")}>中文</button>
        <button class:on={$lang === "en"} onclick={() => setLang("en")}>English</button>
      </div>
    </div>
  </header>

  <section class="grid" class:intro>
    <!-- 继续阅读：主卡片，占两列 -->
    <article class="bento hero">
      <p class="eyebrow">{$dict.continueReading}</p>
      <h1>{book?.title ?? "考研政治核心背诵笔记"}</h1>
      <p class="muted">
        {#if progressPct > 0}
          {$dict.readProgress(progressPct, progressLine + 1, totalLines)}
        {:else}
          {book ? $dict.bookMeta(book.paragraph_count, book.total_chars) : "马原导论 · 第 3 条 / 共 5 条"}
        {/if}
      </p>
      <div class="flow-preview">
        <p class="line dim">马克思主义的基本立场：以人民为中心。</p>
        <p class="line focus">马克思主义的基本方法：辩证唯物主义和历史唯物主义。</p>
        <p class="line dim">马克思主义产生的条件：社会根源、阶级基础、直接理论来源。</p>
      </div>
      <button class="primary" disabled={!book} onclick={openReader}><Icon name="play" size={16} /> {$dict.continueFlow}</button>
    </article>

    <!-- 倍速 -->
    <article class="bento">
      <p class="eyebrow"><Icon name="speed" size={14} /> {$dict.speed}</p>
      <p class="big">{speed.toFixed(1)}×</p>
      <input type="range" min="0.5" max="3" step="0.1" bind:value={speed} aria-label={$dict.speed} />
      <p class="muted">{$dict.wpm(Math.round(220 * speed))}</p>
    </article>

    <!-- 氛围音 -->
    <article class="bento">
      <p class="eyebrow"><Icon name="rain" size={14} /> {$dict.ambience}</p>
      <p class="big">{noise ? $dict.ambRainOn : $dict.ambOff}</p>
      <button onclick={() => (noise = !noise)}>{noise ? $dict.ambTurnOff : $dict.ambTurnOn}</button>
    </article>

    <!-- 字体：一个格子，点按切换 -->
    <article class="bento">
      <p class="eyebrow"><Icon name="font" size={14} /> {$dict.font}</p>
      <p class="big">{fontLabel(fontKey, $lang)}</p>
      <button
        onclick={() => {
          const i = HOME_FONTS.indexOf(fontKey);
          fontKey = HOME_FONTS[(i + 1) % HOME_FONTS.length];
          try {
            localStorage.setItem("flowreader-font", fontKey);
          } catch {
            /* 忽略 */
          }
        }}
      >
        {$dict.switchFont}
      </button>
    </article>

    <!-- 书架 -->
    <article class="bento">
      <p class="eyebrow"><Icon name="book" size={14} /> {$dict.shelf}</p>
      <p class="big">{$dict.bookCount(book ? 1 : 3)}</p>
      <p class="muted">{book?.title ?? "考研政治背诵笔记 · 考研英语阅读话题 · 生化能量代谢"}</p>
    </article>

    <!-- 后端连接状态（M0 验证用） -->
    <article class="bento">
      <p class="eyebrow"><Icon name="settings" size={14} /> {$dict.backendStatus}</p>
      <p class="muted">{backend}</p>
    </article>
  </section>

  <!-- v4.3 §1：阅读记录——最近读过的章节，点一条回到当时位置继续读。 -->
  <section class="bento history">
    <p class="eyebrow"><Icon name="history" size={14} /> {$dict.historyTitle}</p>
    {#if historyItems.length > 0}
      <ul class="history-list">
        {#each historyItems as h}
          <li>
            <button class="history-item" onclick={() => continueFrom(h)}>
              <span class="history-main">
                <span class="history-chapter">{h.chapter}</span>
                <span class="muted">
                  {#if h.para_total > 0}
                    {$dict.historyPara(h.para_pos, h.para_total)}
                  {/if}
                  {formatRecency(h.updated_at, $lang)}
                </span>
              </span>
              <span class="history-go"><Icon name="chevron-right" size={16} /></span>
            </button>
          </li>
        {/each}
      </ul>
    {:else}
      <p class="muted">{$dict.historyEmpty}</p>
    {/if}
  </section>
</main>

<style>
  .page {
    max-width: 1080px;
    margin: 0 auto;
    padding: 24px;
  }

  .topbar {
    display: flex;
    justify-content: space-between;
    align-items: baseline;
    padding: 8px 4px 20px;
  }

  .brand {
    font-size: 20px;
    font-weight: 700;
    display: flex;
    align-items: center;
    gap: 8px;
  }

  .topbar-sub {
    color: var(--text-2);
    font-size: 14px;
  }

  /* Bento 网格：桌面端 3 列，窄屏（竖屏）自动 1 列 */
  .grid {
    display: grid;
    grid-template-columns: repeat(3, 1fr);
    gap: var(--gap);
  }

  .hero {
    grid-column: span 2;
  }

  /* v5：Bento 卡片首次进入时依次上升淡入（每个会话只做一次）。 */
  .grid.intro .bento {
    animation: card-rise 350ms cubic-bezier(0.33, 1, 0.68, 1) both;
  }

  .grid.intro .bento:nth-child(2) {
    animation-delay: 40ms;
  }

  .grid.intro .bento:nth-child(3) {
    animation-delay: 80ms;
  }

  .grid.intro .bento:nth-child(4) {
    animation-delay: 120ms;
  }

  .grid.intro .bento:nth-child(5) {
    animation-delay: 160ms;
  }

  @keyframes card-rise {
    from {
      opacity: 0;
      transform: translateY(12px);
    }
    to {
      opacity: 1;
      transform: translateY(0);
    }
  }

  @media (prefers-reduced-motion: reduce) {
    .grid.intro .bento {
      animation: none;
    }
  }

  @media (max-width: 720px) {
    .grid {
      grid-template-columns: 1fr;
    }
    .hero {
      grid-column: span 1;
    }
  }

  /* 横屏（手机横置）：Bento 网格改为两列宽排，卡片不溢出、不挤压 */
  @media (orientation: landscape) and (max-width: 900px) {
    .grid {
      grid-template-columns: repeat(2, 1fr);
    }
    .hero {
      grid-column: span 2;
    }
  }

  .eyebrow {
    color: var(--text-3);
    font-size: 13px;
    margin: 0 0 8px;
    display: flex;
    align-items: center;
    gap: 6px;
  }

  .primary {
    display: inline-flex;
    align-items: center;
    gap: 6px;
  }

  h1 {
    font-size: 22px;
    margin: 0 0 4px;
  }

  .big {
    font-size: 28px;
    font-weight: 700;
    margin: 4px 0 8px;
  }

  .muted {
    color: var(--text-2);
    font-size: 14px;
    margin: 4px 0;
  }

  /* 流动阅读预览：焦点行橙色指示 + 淡入 */
  .flow-preview {
    background: var(--surface-2);
    border-radius: var(--radius-md);
    padding: 16px;
    margin: 16px 0;
  }

  .line {
    margin: 6px 0;
    transition: opacity 0.3s ease;
  }

  .line.dim {
    opacity: 0.45;
  }

  .line.focus {
    font-weight: 600;
    border-left: 3px solid var(--accent);
    padding-left: 10px;
    animation: rise 0.3s ease;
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

  input[type="range"] {
    width: 100%;
    accent-color: var(--accent);
  }

  /* v4.3 §5：首页夜间切换按钮（胶囊样式，与阅读页一致）。 */
  .night-btn {
    height: 32px;
    padding: 0 10px;
    border-radius: 999px;
    background: var(--surface-2);
    color: var(--text);
    font-size: 13px;
    display: inline-flex;
    align-items: center;
    gap: 4px;
  }

  .night-btn.on {
    background: var(--accent-soft);
    color: var(--accent-text);
  }

  /* 界面语言切换：分段按钮，与夜间按钮同高（32px）。 */
  .lang-switch {
    display: inline-flex;
    background: var(--surface-2);
    border-radius: 999px;
    padding: 3px;
    gap: 2px;
  }

  .lang-switch button {
    height: 26px;
    padding: 0 10px;
    border-radius: 999px;
    background: none;
    font-size: 12px;
    color: var(--text-2);
  }

  .lang-switch button.on {
    background: var(--surface-1);
    color: var(--text);
    font-weight: 600;
  }

  /* v4.3 §1：阅读记录区 */
  .topbar-right {
    display: flex;
    align-items: center;
    gap: 8px;
  }

  .history {
    margin-top: var(--gap);
  }

  .history-list {
    list-style: none;
    margin: 0;
    padding: 0;
    display: flex;
    flex-direction: column;
    gap: 4px;
  }

  .history-item {
    width: 100%;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    background: var(--surface-2);
    border-radius: var(--radius-md);
    padding: 12px 14px;
    text-align: left;
    color: var(--text);
  }

  .history-main {
    display: flex;
    flex-direction: column;
    gap: 2px;
    min-width: 0;
  }

  .history-chapter {
    font-weight: 600;
    font-size: 15px;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .history-go {
    color: var(--text-3);
    flex-shrink: 0;
  }
</style>
