// 与 Rust flow-core 的 serde 结构一一对应。
// ParaStyle 在 Rust 侧是 #[serde(rename_all = "snake_case")]。

export type ParaStyle = "title" | "heading1" | "heading2" | "heading3" | "body" | "quote";

export interface Chapter {
  title: string;
  level: number;
  start_para: number;
  end_para: number;
}

export type NodeKind = "table" | "image";

export interface ReviewNode {
  id: string;
  chapter: string;
  title: string;
  summary: string;
  para_index: number;
  kind: NodeKind;
}

export interface AmbienceSound {
  id: string;
  vol: number;
}

export interface AmbienceState {
  sounds: AmbienceSound[];
  muted: boolean;
}

export interface Paragraph {
  text: string;
  style: ParaStyle;
}

export interface FlowDocument {
  title: string;
  paragraphs: Paragraph[];
  chapters: Chapter[];
  nodes: ReviewNode[];
}

export interface BookInfo {
  id: string;
  title: string;
  source: string;
  total_chars: number;
  paragraph_count: number;
}

export interface Progress {
  book_id: string;
  line_index: number;
  speed: number;
  updated_at: number;
  ambience?: AmbienceState | null;
}

/** 渲染用的一行。 */
export interface ReaderLine {
  text: string;
  paraIndex: number;
  lineInPara: number;
  isHeading: boolean;
}
