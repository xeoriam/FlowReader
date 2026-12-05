<script lang="ts">
  import { onDestroy, onMount } from "svelte";
  import { resolveNight } from "$lib/night";

  let { onDone }: { onDone: () => void } = $props();

  // 开屏时间线（总计约 1 秒）：
  // in（0–320ms）：小猫 + 字标淡入浮现
  // hold（320–680ms）：停留，小猫轻轻"呼吸"，橙色细线长出
  // out（680–1010ms）：内容淡出上浮，两边白板像拉幕一样向左右滑开，露出首页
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
    later(finish, 320);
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
  <div class="panel left" aria-hidden="true"></div>
  <div class="panel right" aria-hidden="true"></div>
  <div class="content">
    <img class="kitten" src="/splash-kitten.png" alt="FlowReader 暹罗小猫" draggable="false" />
    <div class="wordmark">FlowReader<span class="dot">.</span></div>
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
    -webkit-tap-highlight-color: transparent;
  }

  .panel {
    position: absolute;
    top: 0;
    bottom: 0;
    width: 50.5%;
    background: #ffffff;
    transition: transform 0.32s cubic-bezier(0.7, 0, 0.84, 0);
    will-change: transform;
  }
  .panel.left {
    left: 0;
  }
  .panel.right {
    right: 0;
  }
  .splash.night .panel {
    background: #f5efe0;
  }
  /* 拉开：左右两块白板向两边滑走 */
  .splash.phase-out .panel.left {
    transform: translateX(-101%);
  }
  .splash.phase-out .panel.right {
    transform: translateX(101%);
  }

  .content {
    position: absolute;
    inset: 0;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 14px;
    transition:
      opacity 0.2s ease-in,
      transform 0.3s cubic-bezier(0.22, 1, 0.36, 1);
    will-change: opacity, transform;
  }
  .splash.phase-in .content {
    opacity: 0;
    transform: translateY(10px) scale(0.94);
  }
  .splash.phase-hold .content {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
  .splash.phase-out .content {
    opacity: 0;
    transform: translateY(-8px) scale(1.05);
    transition:
      opacity 0.2s ease-in,
      transform 0.2s ease-in;
  }

  .kitten {
    width: min(46vw, 240px);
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

  .wordmark {
    font-size: 26px;
    font-weight: 600;
    letter-spacing: 0.04em;
    color: #222222;
  }
  .splash.night .wordmark {
    color: #3a3128;
  }
  .wordmark .dot {
    color: #ff7a45;
  }

  .rule {
    width: 0;
    height: 2px;
    border-radius: 2px;
    background: #ff7a45;
    transition: width 0.3s cubic-bezier(0.22, 1, 0.36, 1);
  }
  .splash.phase-hold .rule,
  .splash.phase-out .rule {
    width: 56px;
  }

  @media (prefers-reduced-motion: reduce) {
    .panel,
    .content,
    .rule {
      transition-duration: 0.15s;
    }
    .splash.phase-hold .kitten {
      animation: none;
    }
  }
</style>
