<script lang="ts">
  import { onDestroy, onMount } from "svelte";
  import { resolveNight } from "$lib/night";

  let { onDone }: { onDone: () => void } = $props();

  // 开屏时间线（总计约 1 秒）——宫崎骏动漫风木质格纹窗：
  // in（0–320ms）：窗户 + 小猫浮现
  // hold（320–680ms）：停留；小猫呼吸、轻轻点头，约 480ms 时眨一次眼；云慢慢飘
  // out（680–1010ms）：伴随木窗咯吱声，两扇窗格向左右滑开，露出蓝天；随后整幕淡去，露出首页
  // 声音：约 300ms 时小猫轻叫一声；680ms 窗开时咯吱一声（尽力播放，浏览器不允许自动播放时会静默跳过）
  let phase = $state<"in" | "hold" | "out">("in");
  let night = $state(false);
  let blink = $state(false);
  let done = false;

  let timers: ReturnType<typeof setTimeout>[] = [];
  function later(fn: () => void, ms: number) {
    timers.push(setTimeout(fn, ms));
  }

  let meowAudio: HTMLAudioElement | null = null;
  let creakAudio: HTMLAudioElement | null = null;
  function playSound(a: HTMLAudioElement | null) {
    if (!a) return;
    try {
      a.currentTime = 0;
      void a.play().catch(() => {});
    } catch {
      /* 忽略：不允许自动播放时静默跳过 */
    }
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
    meowAudio = new Audio("/sounds/sfx/kitten-meow.mp3");
    meowAudio.preload = "auto";
    meowAudio.volume = 0.9;
    creakAudio = new Audio("/sounds/sfx/window-creak.mp3");
    creakAudio.preload = "auto";
    creakAudio.volume = 0.8;

    const reduced = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    if (reduced) {
      // 减弱动态：不做开窗动画、不放声音，只短暂淡出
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
      playSound(meowAudio);
    }, 300);
    later(() => {
      blink = true;
    }, 480);
    later(() => {
      blink = false;
    }, 620);
    later(() => {
      phase = "out";
      playSound(creakAudio);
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
    <div class="scene">
      <div class="window" aria-label="FlowReader window">
        <div class="sky" aria-hidden="true">
          <div class="sun"></div>
          <div class="cloud c1"></div>
          <div class="cloud c2"></div>
          <div class="hill h1"></div>
          <div class="hill h2"></div>
        </div>
        <div class="sash sash-l" aria-hidden="true">
          <div class="bar bar-h1"></div>
          <div class="bar bar-h2"></div>
          <div class="bar bar-v"></div>
          <div class="shine"></div>
        </div>
        <div class="sash sash-r" aria-hidden="true">
          <div class="bar bar-h1"></div>
          <div class="bar bar-h2"></div>
          <div class="bar bar-v"></div>
          <div class="shine"></div>
        </div>
      </div>
      <div class="sill" aria-hidden="true"></div>
      <div class="kitten-wrap" class:blink aria-hidden="true">
        <img class="kitten" src="/splash-kitten.png" alt="FlowReader Siamese kitten" draggable="false" />
        <span class="lid lid-l"></span>
        <span class="lid lid-r"></span>
      </div>
    </div>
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
    background: #fff8ec;
    -webkit-tap-highlight-color: transparent;
    transition: background-color 0.33s ease;
  }
  .splash.night {
    background: #f5efe0;
  }
  /* 拉开后幕布淡去，首页从窗后透出来 */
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
    gap: 14px;
    transition: opacity 0.2s ease-in;
  }

  /* —— 场景：窗 + 窗台 + 小猫 —— */
  .scene {
    position: relative;
    width: min(76vw, 300px);
  }

  /* —— 宫崎骏风木质格纹窗 —— */
  .window {
    position: relative;
    aspect-ratio: 3 / 3.4;
    overflow: hidden;
    border: 10px solid #b98a5e;
    border-radius: 12px;
    box-shadow:
      0 0 0 2px #8a6742,
      10px 12px 0 rgba(138, 103, 66, 0.14);
    background: #bfe3f2;
  }
  .sky {
    position: absolute;
    inset: 0;
    background: linear-gradient(180deg, #a8d8ea 0%, #cdeaf5 45%, #eaf6fb 68%, #e4efc9 100%);
  }
  .sun {
    position: absolute;
    top: 11%;
    right: 13%;
    width: 36px;
    height: 36px;
    border-radius: 50%;
    background: radial-gradient(circle, #fff6c2 0%, #ffe98a 55%, rgba(255, 233, 138, 0) 76%);
  }
  .cloud {
    position: absolute;
    background: rgba(255, 255, 255, 0.92);
    border-radius: 999px;
  }
  .cloud.c1 {
    top: 17%;
    left: 9%;
    width: 54px;
    height: 16px;
    animation: drift 5s ease-in-out infinite alternate;
  }
  .cloud.c2 {
    top: 32%;
    left: 46%;
    width: 38px;
    height: 12px;
    animation: drift 6s ease-in-out infinite alternate-reverse;
  }
  @keyframes drift {
    from {
      transform: translateX(-4px);
    }
    to {
      transform: translateX(5px);
    }
  }
  .hill {
    position: absolute;
    bottom: -8px;
    border-radius: 50% 50% 0 0 / 100% 100% 0 0;
  }
  .hill.h1 {
    left: -18%;
    width: 75%;
    height: 30%;
    background: #a8c98d;
  }
  .hill.h2 {
    right: -14%;
    width: 68%;
    height: 24%;
    background: #8fbf74;
  }

  /* 两扇窗格：木质格纹 + 玻璃反光；拉开时向左右滑进窗框 */
  .sash {
    position: absolute;
    top: 0;
    bottom: 0;
    width: 50%;
    background: linear-gradient(180deg, rgba(255, 255, 255, 0.22), rgba(255, 255, 255, 0.06));
    transition: transform 0.33s cubic-bezier(0.7, 0, 0.84, 0);
    will-change: transform;
  }
  .sash-l {
    left: 0;
  }
  .sash-r {
    right: 0;
  }
  .splash.phase-out .sash-l {
    transform: translateX(-103%);
  }
  .splash.phase-out .sash-r {
    transform: translateX(103%);
  }
  .bar {
    position: absolute;
    background: #a9805b;
    border-radius: 2px;
    box-shadow: inset 0 2px 0 rgba(255, 255, 255, 0.25);
  }
  .bar-h1,
  .bar-h2 {
    left: 0;
    right: 0;
    height: 8px;
  }
  .bar-h1 {
    top: 32%;
  }
  .bar-h2 {
    top: 65%;
  }
  .bar-v {
    top: 0;
    bottom: 0;
    width: 8px;
  }
  .sash-l .bar-v {
    right: 0;
  }
  .sash-r .bar-v {
    left: 0;
  }
  .shine {
    position: absolute;
    inset: 0;
    background: linear-gradient(
      115deg,
      rgba(255, 255, 255, 0.34) 0%,
      rgba(255, 255, 255, 0.08) 32%,
      transparent 55%
    );
  }

  /* 窗台 */
  .sill {
    width: calc(100% + 26px);
    height: 12px;
    margin: -2px 0 0 -13px;
    background: #a9805b;
    border-radius: 4px;
    box-shadow:
      0 0 0 2px #8a6742,
      0 4px 0 rgba(138, 103, 66, 0.16);
  }

  /* —— 小猫：坐在窗台上 —— */
  .kitten-wrap {
    position: absolute;
    left: 50%;
    bottom: 10px;
    width: 138px;
    margin-left: -69px;
  }
  .kitten {
    display: block;
    width: 100%;
    height: auto;
    image-rendering: pixelated;
    user-select: none;
  }
  /* 停留时轻轻呼吸 + 点头 */
  .splash.phase-hold .kitten {
    animation: breathe 0.36s ease-in-out;
  }
  @keyframes breathe {
    0% {
      transform: translateY(0) scale(1);
    }
    50% {
      transform: translateY(-2px) scale(1.015);
    }
    100% {
      transform: translateY(0) scale(1);
    }
  }
  /* 眨眼：两片与脸同色的眼睑盖住眼睛（位置按蓝眼睛实测坐标） */
  .lid {
    position: absolute;
    display: block;
    background: #43301f;
    transform: scaleY(0);
    transform-origin: top center;
    transition: transform 0.07s ease;
  }
  .lid-l {
    left: 37.4%;
    top: 29.8%;
    width: 9.2%;
    height: 6.4%;
  }
  .lid-r {
    left: 56%;
    top: 27.2%;
    width: 7.9%;
    height: 6.5%;
  }
  .kitten-wrap.blink .lid {
    transform: scaleY(1);
  }

  /* —— 字标（英文） —— */
  .wordmark {
    font-size: 26px;
    font-weight: 700;
    letter-spacing: 0.02em;
    color: #222222;
    transition: opacity 0.2s ease-in;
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
    transition:
      width 0.3s cubic-bezier(0.22, 1, 0.36, 1),
      opacity 0.2s ease-in;
  }
  .splash.phase-hold .rule,
  .splash.phase-out .rule {
    width: 56px;
  }

  /* —— 各阶段 —— */
  .splash.phase-in .scene,
  .splash.phase-in .wordmark,
  .splash.phase-in .rule {
    opacity: 0;
    transform: translateY(10px) scale(0.96);
  }
  .splash.phase-in .scene {
    transform: translateY(10px) scale(0.94);
  }
  .splash.phase-hold .scene,
  .splash.phase-hold .wordmark,
  .splash.phase-hold .rule {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
  .scene,
  .wordmark,
  .rule {
    transition:
      transform 0.32s cubic-bezier(0.22, 1, 0.36, 1),
      opacity 0.25s ease-in;
  }
  .splash.phase-out .scene,
  .splash.phase-out .wordmark,
  .splash.phase-out .rule {
    opacity: 0;
  }
  /* 场景稍晚一点再淡去，让开窗的动作先看清楚 */
  .splash.phase-out .scene {
    transition-delay: 0.12s;
  }

  @media (prefers-reduced-motion: reduce) {
    .scene,
    .wordmark,
    .rule,
    .sash {
      transition-duration: 0.15s;
    }
    .splash.phase-hold .kitten,
    .cloud {
      animation: none;
    }
  }
</style>
