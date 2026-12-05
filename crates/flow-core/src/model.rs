//! 段落流模型：所有导入格式（TXT / Markdown / DOCX / PDF / OCR）
//! 都先统一转成 `Document`，阅读器、朗读、导出 Word 只认这一种结构。

use serde::{Deserialize, Serialize};

/// 段落样式。只保留阅读必需的四种，不做复杂排版。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ParaStyle {
    Title,
    Heading1,
    Heading2,
    Body,
    Quote,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Paragraph {
    pub text: String,
    pub style: ParaStyle,
}

impl Paragraph {
    pub fn body(text: impl Into<String>) -> Self {
        Self {
            text: text.into(),
            style: ParaStyle::Body,
        }
    }

    /// 字符数（按 Unicode 标量计，中文一个字 = 1）。
    pub fn char_count(&self) -> usize {
        self.text.chars().count()
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Document {
    pub title: String,
    pub paragraphs: Vec<Paragraph>,
}

impl Document {
    pub fn new(title: impl Into<String>, paragraphs: Vec<Paragraph>) -> Self {
        Self {
            title: title.into(),
            paragraphs,
        }
    }

    /// 全文总字数（不含标题）。
    pub fn char_count(&self) -> usize {
        self.paragraphs.iter().map(|p| p.char_count()).sum()
    }

    pub fn paragraph_count(&self) -> usize {
        self.paragraphs.len()
    }

    /// 非空段落数。
    pub fn nonempty_paragraph_count(&self) -> usize {
        self.paragraphs
            .iter()
            .filter(|p| !p.text.trim().is_empty())
            .count()
    }
}

/// 渲染用的一行：由段落按行宽切分而来。
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Line {
    /// 行文本。
    pub text: String,
    /// 所属段落在 Document.paragraphs 中的下标。
    pub para_index: usize,
    /// 该行在其段落内是第几行（0 起）。
    pub line_in_para: usize,
}

/// 把一段按固定字符数切行（中文等宽场景的估算；前端会用 canvas 精确量宽重切，
/// 切行接口保持一致：行只携带文本与归属）。
/// 标题类段落不切分，整段成一行。
pub fn wrap_paragraph(p: &Paragraph, para_index: usize, chars_per_line: usize) -> Vec<Line> {
    let chars_per_line = chars_per_line.max(1);
    let text: Vec<char> = p.text.chars().collect();
    if text.is_empty() {
        return vec![Line {
            text: String::new(),
            para_index,
            line_in_para: 0,
        }];
    }
    if matches!(
        p.style,
        ParaStyle::Title | ParaStyle::Heading1 | ParaStyle::Heading2
    ) {
        return vec![Line {
            text: p.text.clone(),
            para_index,
            line_in_para: 0,
        }];
    }
    text.chunks(chars_per_line)
        .enumerate()
        .map(|(i, chunk)| Line {
            text: chunk.iter().collect(),
            para_index,
            line_in_para: i,
        })
        .collect()
}

/// 整篇文档切行。
pub fn wrap_document(doc: &Document, chars_per_line: usize) -> Vec<Line> {
    doc.paragraphs
        .iter()
        .enumerate()
        .flat_map(|(i, p)| wrap_paragraph(p, i, chars_per_line))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wrap_body_by_chars() {
        let p = Paragraph::body("0123456789".repeat(5));
        let lines = wrap_paragraph(&p, 0, 10);
        assert_eq!(lines.len(), 5);
        assert_eq!(lines[0].text, "0123456789");
        assert_eq!(lines[4].line_in_para, 4);
    }

    #[test]
    fn wrap_heading_is_single_line() {
        let p = Paragraph {
            text: "第一章 辩证唯物论".into(),
            style: ParaStyle::Heading1,
        };
        let lines = wrap_paragraph(&p, 2, 4);
        assert_eq!(lines.len(), 1);
        assert_eq!(lines[0].para_index, 2);
    }

    #[test]
    fn doc_char_count() {
        let doc = Document::new("t", vec![Paragraph::body("你好"), Paragraph::body("世界")]);
        assert_eq!(doc.char_count(), 4);
        assert_eq!(doc.paragraph_count(), 2);
    }
}
