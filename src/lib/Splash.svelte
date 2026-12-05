<script lang="ts">
  import { onDestroy, onMount } from "svelte";
  import { resolveNight } from "$lib/night";

  let { onDone }: { onDone: () => void } = $props();

  // 开屏时间线（总计约 1 秒）——宫崎骏动漫风木质格纹窗，像素块绘画：
  // in（0–250ms）：窗户 + 小猫浮现
  // open（250–700ms）：伴随木窗咯吱声，两扇窗格向左右滑开，露出像素蓝天；
  //   小猫呼吸、轻轻点头，约 480ms 时眨一次眼；550ms 时小猫轻叫一声（开窗在前，喵声在后）
  // out（700–1000ms）：整幕淡去，露出首页
  // 声音尽力播放，浏览器不允许自动播放时会静默跳过
  let phase = $state<"in" | "open" | "out">("in");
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
      phase = "open";
      playSound(creakAudio);
    }, 250);
    later(() => {
      blink = true;
    }, 480);
    later(() => {
      playSound(meowAudio);
    }, 550);
    later(() => {
      blink = false;
    }, 620);
    later(() => {
      phase = "out";
    }, 700);
    later(finish, 1000);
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
  class:phase-open={phase === "open"}
  class:phase-out={phase === "out"}
  onclick={skip}
  role="presentation"
>
  <div class="content">
    <div class="scene">
      <div class="window" aria-label="FlowReader window">
        <img class="sky" src="/splash-sky.png" alt="" aria-hidden="true" draggable="false" />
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
    transition: background-color 0.3s ease;
  }
  .splash.night {
    background: #f5efe0;
  }
  /* 淡出时幕布一起淡去，首页从窗后透出来 */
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

  /* —— 宫崎骏风木质格纹窗（像素块绘画） —— */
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
  /* 像素块天空：整幅都是大像素块画的蓝天、太阳、云和小山丘 */
  .sky {
    position: absolute;
    inset: 0;
    width: 100%;
    height: 100%;
    object-fit: cover;
    image-rendering: pixelated;
    user-select: none;
  }

  /* 两扇窗格：木质格纹 + 玻璃反光；开窗时向左右滑进窗框 */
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
  .splash.phase-open .sash-l,
  .splash.phase-out .sash-l {
    transform: translateX(-103%);
  }
  .splash.phase-open .sash-r,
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
  /* 开窗停留时轻轻呼吸 + 点头 */
  .splash.phase-open .kitten {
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
  .splash.phase-open .rule,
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
  .splash.phase-open .scene,
  .splash.phase-open .wordmark,
  .splash.phase-open .rule {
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

  @media (prefers-reduced-motion: reduce) {
    .scene,
    .wordmark,
    .rule,
    .sash {
      transition-duration: 0.15s;
    }
    .splash.phase-open .kitten {
      animation: none;
    }
  }
</style>
