<!-- 灵动滑杆（v4 §4.1）：流动速度 / 音量 / 字号共用同一套样式。
  轨道 3px 圆角、填充柔和渐变、拇指 16px 带轻微阴影与按压反馈、
  拖动时数值气泡跟随、松手 150ms 回弹过渡；两端极淡刻度标记。 -->
<script lang="ts">
  interface Props {
    value: number;
    min?: number;
    max?: number;
    step?: number;
    /** 气泡里显示的文字，如 2.5× / 60%。 */
    format?: (v: number) => string;
    label?: string;
    disabled?: boolean;
    oninput?: (v: number) => void;
    onchange?: (v: number) => void;
  }

  let {
    value = $bindable(),
    min = 0,
    max = 1,
    step = 0.01,
    format = (v: number) => String(v),
    label = "",
    disabled = false,
    oninput,
    onchange,
  }: Props = $props();

  let dragging = $state(false);
  let bubbleVisible = $state(false);
  let hideTimer: ReturnType<typeof setTimeout> | null = null;

  const pct = $derived(
    max > min ? Math.min(100, Math.max(0, ((value - min) / (max - min)) * 100)) : 0,
  );

  function showBubble() {
    if (hideTimer) clearTimeout(hideTimer);
    bubbleVisible = true;
  }

  function scheduleHide() {
    // 松手后气泡多留 150ms 再淡出（回弹过渡）。
    if (hideTimer) clearTimeout(hideTimer);
    hideTimer = setTimeout(() => (bubbleVisible = false), 150);
  }

  function handleInput(e: Event) {
    const v = +(e.currentTarget as HTMLInputElement).value;
    value = v;
    oninput?.(v);
  }
</script>

<div
  class="slider"
  class:dragging
  style="--fill: {pct}%; --bubble-left: {pct}%"
>
  <span class="tick tick-start" aria-hidden="true"></span>
  <span class="tick tick-end" aria-hidden="true"></span>
  {#if bubbleVisible}
    <span class="bubble" aria-hidden="true">{format(value)}</span>
  {/if}
  <input
    type="range"
    {min}
    {max}
    {step}
    {value}
    {disabled}
    aria-label={label}
    oninput={handleInput}
    onchange={() => onchange?.(value)}
    onpointerdown={() => {
      dragging = true;
      showBubble();
    }}
    onpointerup={() => {
      dragging = false;
      scheduleHide();
    }}
    onpointercancel={() => {
      dragging = false;
      scheduleHide();
    }}
    onfocus={showBubble}
    onblur={scheduleHide}
  />
</div>

<style>
  .slider {
    position: relative;
    width: 100%;
    height: 28px;
    display: flex;
    align-items: center;
  }

  .tick {
    position: absolute;
    top: 50%;
    width: 3px;
    height: 3px;
    border-radius: 50%;
    background: var(--surface-3);
    transform: translateY(-50%);
    pointer-events: none;
  }

  .tick-start {
    left: 1px;
  }

  .tick-end {
    right: 1px;
  }

  .bubble {
    position: absolute;
    left: var(--bubble-left);
    bottom: 100%;
    transform: translateX(-50%);
    background: #1a1a18;
    color: #fff;
    font-size: 12px;
    line-height: 1;
    padding: 5px 8px;
    border-radius: 999px;
    white-space: nowrap;
    pointer-events: none;
    animation: bubble-in 0.15s ease;
    z-index: 5;
  }

  @keyframes bubble-in {
    from {
      opacity: 0;
      transform: translate(-50%, 3px);
    }
    to {
      opacity: 1;
      transform: translate(-50%, 0);
    }
  }

  input[type="range"] {
    -webkit-appearance: none;
    appearance: none;
    width: 100%;
    height: 28px;
    background: transparent;
    cursor: pointer;
    margin: 0;
  }

  input[type="range"]::-webkit-slider-runnable-track {
    height: 3px;
    border-radius: 2px;
    background: linear-gradient(
      to right,
      #ffb08a 0%,
      var(--accent) var(--fill),
      var(--surface-3) var(--fill)
    );
  }

  input[type="range"]::-webkit-slider-thumb {
    -webkit-appearance: none;
    appearance: none;
    width: 16px;
    height: 16px;
    border-radius: 50%;
    background: #fff;
    border: 1.5px solid var(--accent);
    box-shadow: 0 1px 4px rgba(0, 0, 0, 0.18);
    margin-top: -6.5px;
    transition: transform 0.15s ease, box-shadow 0.15s ease;
  }

  .dragging input[type="range"]::-webkit-slider-thumb,
  input[type="range"]:active::-webkit-slider-thumb {
    transform: scale(1.25);
    box-shadow: 0 2px 8px rgba(0, 0, 0, 0.22);
  }

  input[type="range"]::-moz-range-track {
    height: 3px;
    border-radius: 2px;
    background: var(--surface-3);
  }

  input[type="range"]::-moz-range-progress {
    height: 3px;
    border-radius: 2px;
    background: linear-gradient(to right, #ffb08a, var(--accent));
  }

  input[type="range"]::-moz-range-thumb {
    width: 13px;
    height: 13px;
    border-radius: 50%;
    background: #fff;
    border: 1.5px solid var(--accent);
    box-shadow: 0 1px 4px rgba(0, 0, 0, 0.18);
    transition: transform 0.15s ease, box-shadow 0.15s ease;
  }

  .dragging input[type="range"]::-moz-range-thumb,
  input[type="range"]:active::-moz-range-thumb {
    transform: scale(1.25);
    box-shadow: 0 2px 8px rgba(0, 0, 0, 0.22);
  }

  input[type="range"]:disabled {
    opacity: 0.45;
    cursor: default;
  }
</style>
