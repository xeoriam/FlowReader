// 动效语言（v5）：全 App 统一的时长、缓动与“减弱动态”判断。
//
// 交接文档《FlowReader 音效与动作效果方案》的约定：
// - 时长：微反馈 150ms（按压）、常规 250ms（栏收起、卡片）、场景切换 350ms（章节、模式）。
// - 缓动：进入 easeOutCubic、退出 easeInCubic；弹性只用在浮球吸附（阻尼比约 0.7）。
// - 只动画 transform / opacity，不动画 width/height/top/left（会掉帧）。
// - 系统开启“减弱动态效果”（prefers-reduced-motion）时，退化为 100ms 或直接切换。
//
// 这里只有常量和判断函数；具体动画在各组件的 CSS 里复用这些值。

export const DUR = {
  /** 微反馈：按压、按钮回弹。 */
  micro: 150,
  /** 常规：底部栏收起、卡片、toast。 */
  base: 250,
  /** 场景切换：章节、模式。 */
  scene: 350,
} as const;

export const EASE = {
  /** 进入：easeOutCubic，快起慢收，像东西浮上来。 */
  enter: "cubic-bezier(0.33, 1, 0.68, 1)",
  /** 退出：easeInCubic，慢起快走，像东西沉下去。 */
  exit: "cubic-bezier(0.32, 0, 0.67, 0)",
  /** 弹性（轻微过冲）：只给浮球吸附这类“有物理感”的动作。 */
  spring: "cubic-bezier(0.34, 1.56, 0.64, 1)",
} as const;

/** 系统“减弱动态效果”是否开启。 */
export function reducedMotion(): boolean {
  if (typeof window === "undefined" || !window.matchMedia) return false;
  try {
    return window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  } catch {
    return false;
  }
}

/** 动效时长：减弱动态时压到 ≤100ms（或调用方直接跳过动画）。 */
export function motionMs(ms: number): number {
  return reducedMotion() ? Math.min(100, ms) : ms;
}
