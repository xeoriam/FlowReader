<script lang="ts">
  import { onDestroy, onMount } from "svelte";
  import { resolveNight } from "$lib/night";

  let { onDone }: { onDone: () => void } = $props();

  // 开屏时间线（总计约 1 秒）——像素小窗：
  // in（0–320ms）：小窗从小浮现（0.9→1）
  // hold（320–680ms）：停留，小猫轻轻"呼吸"，橙色细线长出
  // out（680–1010ms）：小窗像被拉开一样向外放大到全屏，边框淡去，露出首页
  let phase = $state<"in" | "hold" | "out">("in");
  let night = $state(false);
  let done = false;

  let timers: ReturnType<typeof setTimeout>[] = [];
  function later(fn: () => void, ms: number) {
    timers.push(setTimeout(fn, ms));
  }

  function finish() {
    if (done) return;
    done = true;
    timers.forEach(clearTimeout);
    timers = [];
    onDone();
  }

  // 点一下直接跳过
  function skip() {
    if (phase === "out" || done) return;
    phase = "out";
    later(finish, 340);
  }

  onMount(() => {
    night = resolveNight();
    const reduced = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    if (reduced) {
      // 减弱动态：不做拉开，只短暂淡出
      later(() => {
        phase = "out";
      }, 250);
      later(finish, 450);
      return;
    }
    later(() => {
      phase = "hold";
    }, 320);
    later(() => {
      phase = "out";
    }, 680);
    later(finish, 1010);
    // 兜底：1.5 秒内一定消失，绝不卡住用户
    later(finish, 1500);
  });

  onDestroy(() => {
    timers.forEach(clearTimeout);
  });
</script>

<!-- svelte-ignore a11y_click_events_have_key_events -->
<!-- svelte-ignore a11y_no_static_element_interactions -->
<div
  class="splash"
  class:night
  class:phase-in={phase === "in"}
  class:phase-hold={phase === "hold"}
  class:phase-out={phase === "out"}
  onclick={skip}
  role="presentation"
>
  <div class="content">
    <div class="window" aria-label="FlowReader">
      <div class="titlebar">
        <span class="title">FlowReader</span>
        <span class="dots" aria-hidden="true">
          <i class="dot orange"></i>
          <i class="dot"></i>
          <i class="dot"></i>
        </span>
      </div>
      <div class="glass">
        <img class="kitten" src="/splash-kitten.png" alt="FlowReader 暹罗小猫" draggable="false" />
      </div>
    </div>
    <div class="tagline">浮现阅读 · 免手翻</div>
    <div class="rule" aria-hidden="true"></div>
  </div>
</div>

<style>
  .splash {
    position: fixed;
    inset: 0;
    z-index: 999;
    overflow: hidden;
    cursor: pointer;
    background: #ffffff;
    -webkit-tap-highlight-color: transparent;
    transition: background-color 0.33s ease;
  }
  .splash.night {
    background: #f5efe0;
  }
  /* 拉开时白幕也一起淡去，首页从小窗后透出来 */
  .splash.phase-out {
    background-color: transparent;
  }
  .splash.night.phase-out {
    background-color: transparent;
  }

  .content {
    position: absolute;
    inset: 0;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 16px;
  }

  /* —— 像素小窗 —— */
  .window {
    width: min(68vw, 280px);
    background: #ffffff;
    border: 3px solid #2b2b2b;
    box-shadow: 8px 8px 0 rgba(43, 43, 43, 0.12);
    transform-origin: center center;
    transition:
      transform 0.33s cubic-bezier(0.7, 0, 0.84, 0),
      opacity 0.25s ease-in;
    will-change: transform, opacity;
  }
  .splash.night .window {
    background: #fffdf6;
  }
  .titlebar {
    display: flex;
    align-items: center;
    justify-content: space-between;
    height: 30px;
    padding: 0 10px;
    background: #f7f7f5;
    border-bottom: 3px solid #2b2b2b;
  }
  .splash.night .titlebar {
    background: #efe8d8;
  }
  .title {
    font-size: 12px;
    font-weight: 700;
    letter-spacing: 0.06em;
    color: #2b2b2b;
  }
  .dots {
    display: flex;
    gap: 5px;
  }
  .dot {
    width: 10px;
    height: 10px;
    background: #e7e7e3;
    border: 2px solid #2b2b2b;
  }
  .dot.orange {
    background: #ff7a45;
  }
  .glass {
    padding: 10px;
    background: #ffffff;
  }
  .splash.night .glass {
    background: #fffdf6;
  }
  .kitten {
    display: block;
    width: 100%;
    height: auto;
    image-rendering: pixelated;
    user-select: none;
  }
  /* 停留时小猫轻轻"呼吸"一下 */
  .splash.phase-hold .kitten {
    animation: breathe 0.36s ease-in-out;
  }
  @keyframes breathe {
    0% {
      transform: scale(1);
    }
    50% {
      transform: scale(1.018);
    }
    100% {
      transform: scale(1);
    }
  }

  .tagline {
    font-size: 13px;
    letter-spacing: 0.28em;
    color: #8a8a84;
    text-indent: 0.28em;
    transition: opacity 0.2s ease-in;
  }
  .splash.night .tagline {
    color: #9a8f7a;
  }

  .rule {
    width: 0;
    height: 2px;
    border-radius: 2px;
    background: #ff7a45;
    transition:
      width 0.3s cubic-bezier(0.22, 1, 0.36, 1),
      opacity 0.2s ease-in;
  }
  .splash.phase-hold .rule,
  .splash.phase-out .rule {
    width: 56px;
  }

  /* —— 各阶段 —— */
  .splash.phase-in .window {
    opacity: 0;
    transform: translateY(10px) scale(0.9);
  }
  .splash.phase-in .tagline,
  .splash.phase-in .rule {
    opacity: 0;
  }
  .splash.phase-hold .window {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
  .splash.phase-hold .tagline,
  .splash.phase-hold .rule {
    opacity: 1;
  }
  /* 拉开：小窗向外放大到全屏，边框随之淡去，露出首页 */
  .splash.phase-out .window {
    opacity: 0;
    transform: translateY(0) scale(2.6);
  }
  .splash.phase-out .tagline,
  .splash.phase-out .rule {
    opacity: 0;
  }

  @media (prefers-reduced-motion: reduce) {
    .window,
    .tagline,
    .rule {
      transition-duration: 0.15s;
    }
    .splash.phase-hold .kitten {
      animation: none;
    }
  }
</style>
