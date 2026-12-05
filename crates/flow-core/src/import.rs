//! 导入器：TXT / Markdown / DOCX → 段落流 Document。
//! 规则：解析失败必须返回明确错误，绝不静默丢段落；
//! 空段落保留为空行（阅读时跳过，不计入字数）。

use std::fs;
use std::path::Path;

use crate::chapters::{attach_structure, StructureMarker};
use crate::model::{Document, NodeKind, ParaStyle, Paragraph};

pub type ImportResult<T> = Result<T, ImportError>;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ImportError(pub String);

impl std::fmt::Display for ImportError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for ImportError {}

fn io_err(e: std::io::Error) -> ImportError {
    ImportError(format!("读取文件失败：{e}"))
}

/// 从文件扩展名推断格式并导入。
pub fn parse_file(path: impl AsRef<Path>) -> ImportResult<Document> {
    let path = path.as_ref();
    let ext = path
        .extension()
        .and_then(|e| e.to_str())
        .unwrap_or("")
        .to_ascii_lowercase();
    match ext.as_str() {
        "txt" => {
            let text = fs::read_to_string(path).map_err(io_err)?;
            Ok(parse_txt(&text))
        }
        "md" | "markdown" => {
            let text = fs::read_to_string(path).map_err(io_err)?;
            Ok(parse_markdown(&text))
        }
        "docx" => parse_docx(path),
        other => Err(ImportError(format!(
            "不支持的文件格式：.{other}（M1 支持.txt /.md /.docx）"
        ))),
    }
}

/// TXT：每行一段；空行保留为空段落；
/// `# ` → 一级标题，`## ` → 二级标题，`` → 一级标题。
/// 首个非空行若为标题则同时作为文档标题。
pub fn parse_txt(text: &str) -> Document {
    let mut title = String::new();
    let mut paragraphs: Vec<Paragraph> = Vec::new();
    for raw in text.lines() {
        let line = raw.trim_end();
        if line.trim().is_empty() {
            paragraphs.push(Paragraph::body(String::new()));
            continue;
        }
        let (style, body) = classify_plain_line(line);
        if title.is_empty() && matches!(style, ParaStyle::Title | ParaStyle::Heading1) {
            title = body.to_string();
        }
        paragraphs.push(Paragraph {
            text: body.to_string(),
            style,
        });
    }
    if title.is_empty() {
        title = "未命名文档".to_string();
    }
    let mut doc = Document::new(title, paragraphs);
    attach_structure(&mut doc, Vec::new());
    doc
}

fn classify_plain_line(line: &str) -> (ParaStyle, &str) {
    let t = line.trim_start();
    if let Some(rest) = t.strip_prefix("# ") {
        (ParaStyle::Heading1, rest)
    } else if let Some(rest) = t.strip_prefix("## ") {
        (ParaStyle::Heading2, rest)
    } else if t.starts_with('\u{3010}') && t.ends_with('\u{3011}') {
        (ParaStyle::Heading1, t)
    } else if t.starts_with("《") && t.ends_with('》') && t.chars().count() <= 40 {
        (ParaStyle::Title, t)
    } else {
        (ParaStyle::Body, line)
    }
}

/// Markdown：标题 → 标题样式；引用 → Quote；其余文本 → 正文。
/// 代码块内容按原样收为正文段落，不丢弃。
/// 表格与图片在出现位置记一个回顾节点（见 chapters::attach_structure）。
pub fn parse_markdown(text: &str) -> Document {
    use pulldown_cmark::{Event, Options, Parser, Tag, TagEnd};
    let mut opts = Options::empty();
    opts.insert(Options::ENABLE_TABLES);
    let mut title = String::new();
    let mut paragraphs: Vec<Paragraph> = Vec::new();
    let mut current_style = ParaStyle::Body;
    let mut buf = String::new();
    let mut in_code = false;
    let mut markers: Vec<StructureMarker> = Vec::new();
    let mut in_table = false;
    let mut table_summary = String::new();
    let mut in_image = false;
    let mut image_alt = String::new();

    let flush = |buf: &mut String,
                 style: ParaStyle,
                 paragraphs: &mut Vec<Paragraph>,
                 title: &mut String| {
        let text = buf.trim().to_string();
        buf.clear();
        if text.is_empty() {
            return;
        }
        if title.is_empty() && matches!(style, ParaStyle::Title | ParaStyle::Heading1) {
            *title = text.clone();
        }
        paragraphs.push(Paragraph { text, style });
    };

    for event in Parser::new_ext(text, opts) {
        match event {
            Event::Start(Tag::Heading { level, .. }) => {
                flush(&mut buf, current_style, &mut paragraphs, &mut title);
                current_style = match level {
                    pulldown_cmark::HeadingLevel::H1 => ParaStyle::Heading1,
                    _ => ParaStyle::Heading2,
                };
            }
            Event::End(TagEnd::Heading(_)) => {
                flush(&mut buf, current_style, &mut paragraphs, &mut title);
                current_style = ParaStyle::Body;
            }
            Event::Start(Tag::BlockQuote(_)) => {
                flush(&mut buf, current_style, &mut paragraphs, &mut title);
                current_style = ParaStyle::Quote;
            }
            Event::End(TagEnd::BlockQuote(_)) => {
                flush(&mut buf, current_style, &mut paragraphs, &mut title);
                current_style = ParaStyle::Body;
            }
            Event::Start(Tag::CodeBlock(_)) => in_code = true,
            Event::End(TagEnd::CodeBlock) => {
                in_code = false;
                flush(&mut buf, ParaStyle::Body, &mut paragraphs, &mut title);
            }
            Event::Start(Tag::Table(_)) => {
                in_table = true;
                table_summary.clear();
            }
            Event::End(TagEnd::Table) => {
                in_table = false;
                markers.push(StructureMarker {
                    para_index: paragraphs.len(),
                    kind: NodeKind::Table,
                    summary: if table_summary.trim().is_empty() {
                        "表格".to_string()
                    } else {
                        table_summary.trim().chars().take(40).collect()
                    },
                });
            }
            Event::Start(Tag::Image { .. }) => {
                in_image = true;
                image_alt.clear();
            }
            Event::End(TagEnd::Image) => {
                in_image = false;
                markers.push(StructureMarker {
                    para_index: paragraphs.len(),
                    kind: NodeKind::Image,
                    summary: if image_alt.trim().is_empty() {
                        "图片".to_string()
                    } else {
                        image_alt.trim().chars().take(40).collect()
                    },
                });
            }
            Event::Text(t) => {
                if in_table && table_summary.is_empty() {
                    table_summary.push_str(&t);
                }
                if in_image {
                    image_alt.push_str(&t);
                }
                buf.push_str(&t);
                if in_code {
                    buf.push('\n');
                }
            }
            Event::Code(t) => buf.push_str(&t),
            Event::SoftBreak | Event::HardBreak => buf.push('\n'),
            Event::End(TagEnd::Paragraph) => {
                flush(&mut buf, current_style, &mut paragraphs, &mut title);
            }
            _ => {}
        }
    }
    flush(&mut buf, current_style, &mut paragraphs, &mut title);
    if title.is_empty() {
        title = "未命名文档".to_string();
    }
    let mut doc = Document::new(title, paragraphs);
    attach_structure(&mut doc, markers);
    doc
}

/// DOCX：按文档顺序抽取段落文本；表格按“单元格之间用空格连接、每行一格段落”的方式
/// 展开为正文段落（不丢表内文字）；段落样式按 Word 样式名映射。
pub fn parse_docx(path: impl AsRef<Path>) -> ImportResult<Document> {
    let path = path.as_ref();
    let bytes = fs::read(path).map_err(io_err)?;
    parse_docx_bytes(&bytes, &path.display().to_string())
}

/// DOCX 的字节版：与 parse_docx 同逻辑，`display` 只用于报错文案。
/// 供测试用 docx-rs 现场生成的合成文档直接解析，不依赖磁盘上的样书文件。
pub(crate) fn parse_docx_bytes(bytes: &[u8], display: &str) -> ImportResult<Document> {
    use docx_rs::{
        DocumentChild, ParagraphChild, RunChild, TableCellContent, TableChild, TableRowChild,
    };
    let docx = docx_rs::read_docx(bytes)
        .map_err(|e| ImportError(format!("解析 DOCX 失败（{display}）：{e}")))?;
    let mut paragraphs: Vec<Paragraph> = Vec::new();
    let mut markers: Vec<StructureMarker> = Vec::new();

    /// 段落里是否嵌了图片（w:drawing）。
    fn para_has_drawing(p: &docx_rs::Paragraph) -> bool {
        p.children.iter().any(|child| {
            if let docx_rs::ParagraphChild::Run(run) = child {
                run.children
                    .iter()
                    .any(|rc| matches!(rc, docx_rs::RunChild::Drawing(_)))
            } else {
                false
            }
        })
    }

    fn para_text(p: &docx_rs::Paragraph) -> String {
        let mut out = String::new();
        for child in &p.children {
            if let ParagraphChild::Run(run) = child {
                for rc in &run.children {
                    match rc {
                        RunChild::Text(t) => out.push_str(&t.text),
                        RunChild::Tab(_) => out.push('\t'),
                        RunChild::Break(_) => out.push('\n'),
                        _ => {}
                    }
                }
            }
        }
        out
    }

    fn para_style(p: &docx_rs::Paragraph) -> ParaStyle {
        let name = p
            .property
            .style
            .as_ref()
            .map(|s| s.val.as_str())
            .unwrap_or("");
        match name {
            "Title" => ParaStyle::Title,
            "Heading1" | "Heading 1" => ParaStyle::Heading1,
            "Heading2" | "Heading 2" => ParaStyle::Heading2,
            "Heading3" | "Heading 3" => ParaStyle::Heading3,
            _ => ParaStyle::Body,
        }
    }

    for child in &docx.document.children {
        match child {
            DocumentChild::Paragraph(p) => {
                if para_has_drawing(p) {
                    markers.push(StructureMarker {
                        para_index: paragraphs.len(),
                        kind: NodeKind::Image,
                        summary: para_text(p).trim().chars().take(40).collect(),
                    });
                }
                let text = para_text(p);
                paragraphs.push(Paragraph {
                    text,
                    style: para_style(p),
                });
            }
            DocumentChild::Table(table) => {
                // 节点位置记在表格展开后的首段。
                let table_start = paragraphs.len();
                let mut first_cell = String::new();
                for row_child in &table.rows {
                    let TableChild::TableRow(row) = row_child;
                    for cell_child in &row.cells {
                        let TableRowChild::TableCell(cell) = cell_child;
                        let mut cell_text = String::new();
                        for cc in &cell.children {
                            if let TableCellContent::Paragraph(p) = cc {
                                let t = para_text(p);
                                if !t.trim().is_empty() {
                                    if !cell_text.is_empty() {
                                        cell_text.push(' ');
                                    }
                                    cell_text.push_str(t.trim());
                                }
                            }
                        }
                        if first_cell.is_empty() && !cell_text.trim().is_empty() {
                            first_cell = cell_text.clone();
                        }
                        if !cell_text.trim().is_empty() {
                            paragraphs.push(Paragraph::body(cell_text));
                        }
                    }
                }
                markers.push(StructureMarker {
                    para_index: table_start,
                    kind: NodeKind::Table,
                    summary: if first_cell.trim().is_empty() {
                        "表格".to_string()
                    } else {
                        first_cell.trim().chars().take(40).collect()
                    },
                });
            }
            _ => {}
        }
    }

    // 跳过自动生成的目录块：从单独的“目录”一段起，到最后一个含“（书页 N–M）”
    // 的目录条目为止。目录只在文档开头出现，正文不受影响。
    if let Some(toc_start) = paragraphs.iter().position(|p| p.text.trim() == "目录") {
        if let Some(toc_end) = paragraphs
            .iter()
            .enumerate()
            .skip(toc_start)
            .rev()
            .find(|(_, p)| p.text.contains("书页"))
            .map(|(i, _)| i)
        {
            paragraphs.drain(toc_start..=toc_end);
        }
    }

    if paragraphs.is_empty() {
        return Err(ImportError(format!("DOCX 中没有读到任何段落：{display}")));
    }
    // 标题：优先找含书名的段落；书名可能被拆成两段（如“2027 考研政治”+
    // “核心背诵笔记”），下一段若无空格且拼起来不超过 30 字就接上。
    let title = {
        let idx = paragraphs
            .iter()
            .position(|p| p.text.contains("考研政治") && p.text.trim().chars().count() <= 40);
        if let Some(i) = idx {
            let mut t = paragraphs[i].text.trim().to_string();
            if let Some(next) = paragraphs[i + 1..]
                .iter()
                .find(|p| !p.text.trim().is_empty())
            {
                let nt = next.text.trim();
                if !nt.chars().any(|c| c.is_whitespace())
                    && t.chars().count() + nt.chars().count() <= 30
                {
                    t.push_str(nt);
                }
            }
            Some(t)
        } else {
            paragraphs
                .iter()
                .find(|p| {
                    matches!(p.style, ParaStyle::Title | ParaStyle::Heading1)
                        && !p.text.trim().is_empty()
                        && p.text.trim() != "目录"
                })
                .map(|p| p.text.trim().to_string())
        }
    }
    .unwrap_or_else(|| {
        Path::new(display)
            .file_stem()
            .and_then(|s| s.to_str())
            .unwrap_or("未命名文档")
            .to_string()
    });
    let mut doc = Document::new(title, paragraphs);
    attach_structure(&mut doc, markers);
    Ok(doc)
}

/// 测试用合成 docx：用 docx-rs 现场生成一个小文档，覆盖与真实样书相同的
/// 解析能力——标题、目录块跳过、Heading1/2/3 分章、真实表格、文本表格。
/// 样书（考研政治笔记）已下架，不再依赖它。
#[cfg(test)]
pub(crate) fn synthetic_docx_bytes() -> Vec<u8> {
    use docx_rs::{Docx, Paragraph, Run, Table, TableCell, TableRow};
    fn p(text: &str) -> Paragraph {
        Paragraph::new().add_run(Run::new().add_text(text))
    }
    fn h(text: &str, style: &str) -> Paragraph {
        Paragraph::new()
            .style(style)
            .add_run(Run::new().add_text(text))
    }
    let table = Table::new(vec![
        TableRow::new(vec![
            TableCell::new().add_paragraph(p("名称")),
            TableCell::new().add_paragraph(p("数值")),
        ]),
        TableRow::new(vec![
            TableCell::new().add_paragraph(p("速度")),
            TableCell::new().add_paragraph(p("快速")),
        ]),
    ]);
    let mut cursor = std::io::Cursor::new(Vec::new());
    Docx::new()
        .add_paragraph(h("合成测试文档", "Title"))
        .add_paragraph(p("目录"))
        .add_paragraph(p("第一部分 总论（书页 1–2）"))
        .add_paragraph(p("第一章 绪论（书页 3–4）"))
        .add_paragraph(h("第一部分 总论", "Heading1"))
        .add_paragraph(p("这是总论的第一段正文，介绍全书的主旨与结构。"))
        .add_paragraph(h("第一章 绪论", "Heading2"))
        .add_paragraph(p("绪论正文第一段：说明本章要讨论的基本问题。"))
        .add_paragraph(h("第一节 基本概念", "Heading3"))
        .add_paragraph(p("第一节正文：先给几个关键概念下定义。"))
        .add_table(table)
        .add_paragraph(p("甲 | 乙"))
        .add_paragraph(p("丙 | 丁"))
        .add_paragraph(h("第二章 方法", "Heading2"))
        .add_paragraph(p("第二章正文：介绍本章的研究方法与具体步骤。"))
        .add_paragraph(h("第二部分 总结", "Heading1"))
        .add_paragraph(h("第三章 结论", "Heading2"))
        .add_paragraph(p("结论正文：总结全文并指出不足。"))
        .pack(&mut cursor)
        .expect("生成合成测试 docx 失败");
    cursor.into_inner()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn txt_basic() {
        let doc = parse_txt("# 第一章\n\n正文第一行\n正文第二行\n");
        assert_eq!(doc.title, "第一章");
        assert_eq!(doc.paragraphs[0].style, ParaStyle::Heading1);
        assert_eq!(doc.nonempty_paragraph_count(), 3);
    }

    #[test]
    fn markdown_basic() {
        let doc = parse_markdown("# 标题\n\n段落一\n\n> 引用\n");
        assert_eq!(doc.title, "标题");
        assert!(doc.paragraphs.iter().any(|p| p.style == ParaStyle::Quote));
        assert_eq!(doc.char_count(), 7);
    }

    #[test]
    fn docx_synthetic() {
        let bytes = synthetic_docx_bytes();
        let doc = parse_docx_bytes(&bytes, "合成测试.docx").expect("解析合成 docx 失败");
        assert_eq!(doc.title, "合成测试文档", "title={}", doc.title);
        // 目录块（“目录”～最后一个“（书页 N–M）”条目）已被跳过
        assert!(!doc.paragraphs.iter().any(|p| p.text.trim() == "目录"));
        assert!(!doc.paragraphs.iter().any(|p| p.text.contains("（书页")));
        // 标题 1 + 正文/标题 13 + 表格 4 格 = 18 段
        assert_eq!(doc.paragraph_count(), 18, "paras={}", doc.paragraph_count());
        // 真实表格节点（摘要取首格）+ 文本表格节点（“甲 | 乙”块）各一个。
        assert_eq!(doc.nodes.len(), 2, "nodes={:?}", doc.nodes);
        assert!(doc.nodes.iter().all(|n| n.kind == crate::model::NodeKind::Table));
        assert!(doc.nodes[0].summary.contains("名称"), "nodes={:?}", doc.nodes);
        assert!(doc.nodes[1].summary.contains("甲"), "nodes={:?}", doc.nodes);
    }

    #[test]
    fn markdown_tables_and_images_become_nodes() {
        let doc = parse_markdown(
            "# 标题\n\n| 名称 | 数值 |\n| --- | --- |\n| 速度 | 3 |\n\n![示意图](x.png)\n\n正文\n",
        );
        assert_eq!(doc.chapters.len(), 1);
        assert_eq!(doc.nodes.len(), 2, "nodes={:?}", doc.nodes);
        assert_eq!(doc.nodes[0].kind, crate::model::NodeKind::Table);
        assert_eq!(doc.nodes[1].kind, crate::model::NodeKind::Image);
    }

    #[test]
    fn unsupported_format_errors() {
        let err = parse_file("/tmp/xxx.pdf").unwrap_err();
        assert!(err.0.contains("不支持"), "{err}");
    }
}
