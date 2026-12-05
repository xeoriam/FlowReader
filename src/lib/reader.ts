// 流动阅读的纯前端逻辑：按实测宽度切行 + 节拍（与 Rust metronome 同公式）。
import type { FlowDocument, ReaderLine } from "./types";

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

const HEADING_STYLES = new Set(["title", "heading1", "heading2"]);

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
