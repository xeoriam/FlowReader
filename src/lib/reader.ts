// 流动阅读的纯前端逻辑：按实测宽度切行 + 节拍（与 Rust metronome 同公式）。
import type { FlowDocument, ReaderLine } from "./types";
import type { Lang } from "./i18n";

export const DEFAULT_WPM = 220;

/** 行停留秒数：行字数 / (WPM × 倍速) × 60；句号类 +0.3s，逗号类 +0.15s；夹在 0.4–30s。 */
export function lineDurationSecs(text: string, wpm: number, speed: number): number {
  const w = wpm > 0 ? wpm : DEFAULT_WPM;
  const s = speed > 0 ? speed : 1;
  const chars = [...text].length;
  const base = (chars / (w * s)) * 60;
  let pause = 0;
  for (const ch of text) {
    if ("。！？；".includes(ch)) pause += 0.3;
    else if ("，、".includes(ch)) pause += 0.15;
  }
  return Math.min(30, Math.max(0.4, base + pause));
}

export function wpmAtSpeed(baseWpm: number, speed: number): number {
  return Math.round(baseWpm * speed);
}

/** 用 canvas 实测文字宽度的量尺（按当前字体）。 */
export function createMeasurer(fontPx: number, fontFamily: string) {
  const canvas = document.createElement("canvas");
  const ctx = canvas.getContext("2d");
  if (!ctx) return (_text: string) => fontPx; // 极端兜底
  ctx.font = `${fontPx}px ${fontFamily}`;
  return (text: string) => ctx.measureText(text).width;
}

const HEADING_STYLES = new Set(["title", "heading1", "heading2", "heading3"]);

/**
 * 整篇切行：标题类整段成一行；正文按实测宽度贪心切行（逐字累加，中文全角字天然按字切）。
 * 空段落产出一个空行，播放时跳过（停留 0.4s 下限会由节拍器处理，阅读视图直接跳过空行）。
 */
export function wrapDocument(
  doc: FlowDocument,
  measure: (text: string) => number,
  maxWidthPx: number,
): ReaderLine[] {
  const lines: ReaderLine[] = [];
  doc.paragraphs.forEach((p, paraIndex) => {
    if (p.text.trim() === "") {
      lines.push({ text: "", paraIndex, lineInPara: 0, isHeading: false });
      return;
    }
    if (HEADING_STYLES.has(p.style)) {
      lines.push({ text: p.text, paraIndex, lineInPara: 0, isHeading: true });
      return;
    }
    const chars = [...p.text];
    let current = "";
    let lineInPara = 0;
    for (const ch of chars) {
      const next = current + ch;
      if (current !== "" && measure(next) > maxWidthPx) {
        lines.push({ text: current, paraIndex, lineInPara, isHeading: false });
        lineInPara += 1;
        current = ch;
      } else {
        current = next;
      }
    }
    if (current !== "") {
      lines.push({ text: current, paraIndex, lineInPara, isHeading: false });
    }
  });
  return lines;
}

/** 跳过空行，找下一个可读行的下标；到末尾返回 -1。 */
export function nextReadable(lines: ReaderLine[], from: number): number {
  for (let i = from; i < lines.length; i++) {
    if (lines[i].text.trim() !== "") return i;
  }
  return -1;
}

// ---------- 专注模式（v3 §2，v4.1 §2）：逐字/逐词焦点单元 ----------

/** 是否中文字符。 */
const isCJK = (ch: string) => /[\u4e00-\u9fff\u3400-\u4dbf]/.test(ch);

/**
 * 常用二字词表（v4.1 §2）：中文焦点切分优先按词切。
 * 每个焦点单元只含 1–2 个中文字：表中有的取 2 字词，表中没有的单字自成一单元；
 * 词表只影响切分是否成词，绝不影响“每单元最多 2 字”的硬性保证。
 */
const COMMON_2CHAR = new Set(
  (
    "意识 人脑 机能 属性 世界 物质 存在 运动 发展 规律 客观 主观 实践 认识 改造 尊重 基础 " +
    "理论 来源 直接 德国 古典 哲学 英国 经济 政治 空想 社会 主义 科学 诞生 共产党 宣言 政党 党纲 " +
    "基本 立场 人民 中心 方法 辩证 唯物 历史 问题 思维 关系 第一 第二 同一 实在 基石 核心 根本 " +
    "标志 范畴 本质 现象 内容 形式 原因 结果 可能 现实 必然 偶然 自由 真理 错误 正确 完整 统一 " +
    "对立 矛盾 斗争 转化 质量 数量 飞跃 渐进 否定 肯定 继承 创新 批判 革命 改革 建设 中国 特色 " +
    "时代 现代化 强国 复兴 梦想 奋斗 目标 任务 要求 坚持 推进 落实 深化 全面 协调 持续 健康 稳定 " +
    "和平 安全 环境 生态 文明 精神 文化 教育 科技 人才 驱动 共享 开放 包容 互鉴 共赢 合作 交流 " +
    "对话 协商 民主 法治 公平 正义 平等 人权 尊严 价值 信仰 理想 信念 道德 伦理 责任 义务 权利 " +
    "利益 群体 个人 集体 国家 民族 家庭 市场 政府 企业 学校 农村 城市 区域 全球 国际 国内 国外 " +
    "历史 现在 未来 过去 当代 古代 近代 现代 静止 时空 有限 无限 绝对 相对 联系 系统 结构 功能 " +
    "要素 整体 部分 全局 局部 主次 反映 能动 自觉 自发 王国 条件 决定 根据 时空 规律 认识 " +
    "我们 你们 他们 自己 大家 别人 时间 今天 明天 昨天 早上 晚上 时候 地方 东西 事情 方面 " +
    "情况 目的 意义 作用 影响 变化 过程 阶段 重点 关键 主要 重要 全部 整个 一起 一直 已经 " +
    "正在 将来 开始 结束 出现 发生 进行 完成 实现 提高 增加 减少 改变 变成 成为 认为 觉得 " +
    "知道 了解 明白 清楚 看到 听到 想到 得到 给出 提出 指出 说明 解释 分析 研究 讨论 解决 " +
    "处理 面对 关于 对于 由于 通过 经过 按照 根据 以及 如果 虽然 尽管 即使 只有 只要 无论 " +
    "不但 而且 或者 需要 应该 可以 能够 必须 一定 也许 非常 特别 共同 一般 一些 一切 一样 " +
    "一种 一次 一点 一下 一个 一边 之间 之中 之内 之外 以上 以下 以前 以后 以来 之前 之后 " +
    "其中 其他 另外 此外 同时 反而 相对 相互 彼此 双方 各自 每个 每天 每年 每月 每人 学习 " +
    "工作 生活 阅读 写作 说话 思考 记忆 理解 掌握 应用 练习 考试 成绩 计划 安排 选择 决定 " +
    "努力 放弃 成功 失败 困难 容易 简单 复杂 明确 具体 实际 真实 虚假 好坏 高低 大小 多少 " +
    "长短 快慢 轻重 冷热 新旧 美丑 强弱 马克 恩格斯 列宁 唯物主义 辩证法 唯心主义 形而上学 " +
    "唯物辩证法 历史唯物主义 辩证唯物主义 剩余价值 劳动人民 无产阶级 资产阶级 封建社会 " +
    "资本主义 社会主义 共产主义 生产力 生产关系 经济基础 上层建筑 社会存在 社会意识 " +
    "物质资料 劳动资料 生产资料 消费资料 自然界 人类社会 客观规律 主观能动性 实践基础 " +
    "认识论 方法论 世界观 人生观 价值观 荣辱观 道德观 审美观 幸福观 发展观 政绩观 权力观"
  )
    .split(/\s+/)
    .filter((w) => w.length === 2),
);

/**
 * 把一行文字切成焦点单元（v4.1 §2）：
 * 中文按词语切分，每个单元只含 1–2 个中文字（表中二字词优先成词，不成词的单字自成一单元）；
 * 英文一个单词；标点附在前一单元，空白不占单元。
 * 硬性保证：任一单元的中文字数 ≤ 2。
 */
export function splitFocusUnits(text: string): string[] {
  const chars = [...text];
  const units: string[] = [];
  let word = "";
  const flush = () => {
    if (word) {
      units.push(word);
      word = "";
    }
  };
  for (let i = 0; i < chars.length; i++) {
    const ch = chars[i];
    if (isCJK(ch)) {
      flush();
      const next = chars[i + 1];
      if (next && isCJK(next) && COMMON_2CHAR.has(ch + next)) {
        units.push(ch + next);
        i++;
      } else {
        units.push(ch);
      }
    } else if (/[A-Za-z0-9]/.test(ch)) {
      word += ch;
    } else if (/\s/.test(ch)) {
      flush();
    } else {
      // 标点：跟在当前词后；无词时附在上一单元；都没有则自成单元。
      if (word) word += ch;
      else if (units.length > 0) units[units.length - 1] += ch;
      else units.push(ch);
    }
  }
  flush();
  return units.filter((u) => u.length > 0);
}

/** 某单元的停留毫秒：单元内各字停留之和（沿用节拍器规则）。 */
export function unitDelayMs(unit: string, wpm: number, speed: number): number {
  let total = 0;
  for (const ch of unit) total += charDelayMs(ch, wpm, speed);
  return Math.max(30, total);
}

// ---------- 专注焦点单步推进器（v4 §3）：每次只前进一个单元，绝不跳段 ----------

/** 向目标走一步（单步不变量：无论目标多远，一次只动一个单元）。 */
export function stepToward(current: number, target: number): number {
  if (current === target) return current;
  return current + Math.sign(target - current);
}

/**
 * 焦点推进器：目标位置由 TTS 音频进度或节拍器算出，推进器内部以固定节拍
 * （默认 40ms 一步）逐个单步追上目标，绝不直接跳到目标位置。
 * 音频进度领先时，焦点用“连续单步快进”追上（用户能看到它在走）；
 * 换行/换段时用 reset() 落在新行首字——这是换行，不是段内跳过。
 */
export class FocusStepper {
  current = 0;
  target = 0;
  total = 0;
  stepMs = 40;
  onStep: ((index: number) => void) | null = null;
  private timer: ReturnType<typeof setInterval> | null = null;

  constructor(total: number, onStep?: (index: number) => void) {
    this.total = Math.max(0, total);
    this.onStep = onStep ?? null;
  }

  private clamp(i: number): number {
    return Math.min(Math.max(0, i), Math.max(0, this.total - 1));
  }

  setTotal(total: number) {
    this.total = Math.max(0, total);
    this.current = this.clamp(this.current);
    this.target = this.clamp(this.target);
  }

  setTarget(i: number) {
    this.target = this.clamp(i);
    if (this.current !== this.target) this.start();
  }

  reset(index = 0) {
    this.stop();
    this.current = this.clamp(index);
    this.target = this.current;
    this.onStep?.(this.current);
  }

  /** 同步单步：向目标走一步（定时器与测试共用）。返回是否移动了。 */
  tick(): boolean {
    if (this.current === this.target) return false;
    this.current = stepToward(this.current, this.target);
    this.onStep?.(this.current);
    if (this.current === this.target) this.stop();
    return true;
  }

  start() {
    if (this.timer) return;
    this.timer = setInterval(() => this.tick(), this.stepMs);
  }

  stop() {
    if (this.timer) {
      clearInterval(this.timer);
      this.timer = null;
    }
  }

  dispose() {
    this.stop();
  }
}

// ---------- 简约模式：整章文字连续流动（不按段落分页） ----------

/** 是否词内字符（英文/数字）：只有这类字符连在一起才算“一个词”；
 * 中文按字即边界（字与字之间随时可切），标点也不粘词。 */
const isWordChar = (ch: string | undefined) =>
  ch !== undefined && /[A-Za-z0-9]/.test(ch);

/**
 * 把字符窗口 [start, end) 的两端对齐到单词边界（v4.3 §3）：
 * start 向前退到词首，end 向后扩到词尾，绝不从单词中间截断；
 * 中文按字（无空格即按字切），英文按词。
 */
export function snapWordWindow(
  text: string,
  start: number,
  end: number,
): { start: number; end: number } {
  const chars = [...text];
  let s = Math.max(0, Math.min(start, chars.length));
  let e = Math.max(s, Math.min(end, chars.length));
  // start 处若在词中（前后都是词内字符），一直向前退到词首。
  while (s > 0 && isWordChar(chars[s - 1]) && isWordChar(chars[s])) s--;
  // end 处若在词中（前后都是词内字符），一直向后扩到词尾。
  while (e < chars.length && isWordChar(chars[e - 1]) && isWordChar(chars[e])) e++;
  return { start: s, end: e };
}

/** 相对时间文案（阅读记录与书签共用）：中文“今天 HH:mm / 昨天 HH:mm / M月d日 HH:mm”，英文“Today / Yesterday / M/D”。 */
export function formatRecency(tsSecs: number, lang: Lang = "zh"): string {
  const d = new Date(tsSecs * 1000);
  const now = new Date();
  const hh = String(d.getHours()).padStart(2, "0");
  const mm = String(d.getMinutes()).padStart(2, "0");
  const today = lang === "en" ? "Today" : "今天";
  const yesterday = lang === "en" ? "Yesterday" : "昨天";
  if (d.toDateString() === now.toDateString()) return `${today} ${hh}:${mm}`;
  const y = new Date(now);
  y.setDate(now.getDate() - 1);
  if (d.toDateString() === y.toDateString()) return `${yesterday} ${hh}:${mm}`;
  const md =
    lang === "en"
      ? `${d.getMonth() + 1}/${d.getDate()}`
      : `${d.getMonth() + 1}月${d.getDate()}日`;
  return `${md} ${hh}:${mm}`;
}

/** 连续字符流：整章文字拼成一条带子，每个字符记所属段落下标。 */
export interface CharStream {
  text: string;
  /** 与 text 等长的段落下标表。 */
  paraOf: number[];
}

/** 取 doc 第 fromPara..toPara 段（含两端）的连续字符流；空段跳过。 */
export function buildCharStream(
  doc: FlowDocument,
  fromPara: number,
  toPara: number,
): CharStream {
  const chars: string[] = [];
  const paraOf: number[] = [];
  const end = Math.min(toPara, doc.paragraphs.length - 1);
  for (let i = Math.max(0, fromPara); i <= end; i++) {
    const t = doc.paragraphs[i].text;
    if (t.trim() === "") continue;
    for (const ch of t) {
      chars.push(ch);
      paraOf.push(i);
    }
  }
  return { text: chars.join(""), paraOf };
}

/** 简约模式单字停留毫秒：按倍速折算的字速 + 句末停顿（沿用节拍器规则）。 */
export function charDelayMs(ch: string, wpm: number, speed: number): number {
  const base = 60000 / (Math.max(1, wpm) * Math.max(0.1, speed));
  let extra = 0;
  if ("。！？；".includes(ch)) extra = 300;
  else if ("，、".includes(ch)) extra = 150;
  return Math.max(30, base + extra);
}
