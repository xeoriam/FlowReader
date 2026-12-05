//! 自动分章 + 图表回顾节点（v2 §5）。
//!
//! 分章：优先认 Word 标题样式（Heading1/2/3），再认中文标题文本模式
//! （第X部分/章/节、一、二、、数字编号）；都认不到时按空行 + 字数阈值
//! 切自然段组并标“未分章”。图表节点：导入器在解析时记录真实表格/图片
//! 的位置（StructureMarker），另加文本形态表格（“单元格 | 单元格”行）
//! 的启发式检测——OCR 转出来的 Word 文档常把表格压成这种文本行。

use crate::model::{Chapter, Document, NodeKind, ParaStyle, ReviewNode};

/// 导入器在解析过程中记录的图表位置。
#[derive(Debug, Clone)]
pub struct StructureMarker {
    /// 图表在最终 paragraphs 中的下标（表格展开后的首段位置）。
    pub para_index: usize,
    pub kind: NodeKind,
    /// 图表标题或第一行/第一格文字（作摘要）。
    pub summary: String,
}

/// 章节标题最长字符数（超过的“第X章……”开头行视为正文，不切章）。
const MAX_TITLE_CHARS: usize = 40;
/// 未分章时每组的目标字数。
const UNCHAPTERED_GROUP_CHARS: usize = 3000;

fn is_cn_numeral(ch: char) -> bool {
    matches!(
        ch,
        '零' | '一' | '二' | '三' | '四' | '五' | '六' | '七' | '八' | '九' | '十' | '百'
            | '千' | '两'
    )
}

/// 从“第…章/节/部分”文本里解析级别：部分 → 1，章 → 2，节 → 3。
/// 接受“第七～八章”这种合并章节写法；返回（级别，标志字后的字符下标）。
/// None 表示不是章节标题。
fn part_chapter_level(text: &str) -> Option<(u8, usize)> {
    let t = text.trim_start_matches([' ', '　']);
    let rest = t.strip_prefix('第')?;
    // 序号部分：中文数字、阿拉伯数字、～/－ 连接的范围。
    let mut idx = 0;
    let chars: Vec<char> = rest.chars().collect();
    let mut saw_num = false;
    while idx < chars.len() {
        let c = chars[idx];
        if is_cn_numeral(c) || c.is_ascii_digit() {
            saw_num = true;
            idx += 1;
        } else if (c == '～' || c == '－' || c == '-') && saw_num {
            idx += 1;
        } else {
            break;
        }
    }
    if !saw_num {
        return None;
    }
    let tail: String = chars[idx..].iter().collect();
    // 注意：idx 是 strip 掉“第”之后的坐标，换算回全文坐标要 +1（“第”本身），
    // 再 +1（标志字“章/节”）或 +2（“部分”两字）。
    if tail.starts_with("部分") {
        Some((1, idx + 3))
    } else if tail.starts_with('章') {
        Some((2, idx + 2))
    } else if tail.starts_with('节') {
        Some((3, idx + 2))
    } else {
        None
    }
}

/// 标题行文本模式（正文样式段落也可能携带章节标题）。
/// 返回级别；None 表示不是标题行。
fn text_heading_level(text: &str) -> Option<u8> {
    let t = text.trim();
    if t.is_empty() || t.chars().count() > MAX_TITLE_CHARS {
        return None;
    }
    if let Some((level, after_marker)) = part_chapter_level(t) {
        // 防误伤正文：“第一章的内容是非常丰富的……”——标志字后紧跟正文且整行
        // 较长时不当标题；短标题（“第一章辩证唯物论”）仍认。
        let chars: Vec<char> = t.chars().collect();
        let rest = &chars[after_marker.min(chars.len())..];
        if !rest.is_empty()
            && !rest[0].is_whitespace()
            && t.chars().count() > 16
        {
            return None;
        }
        return Some(level);
    }
    // “一、二、…”中文序号 + 顿号。
    let mut chars = t.chars();
    let mut numeral_len = 0;
    while let Some(c) = chars.next() {
        if is_cn_numeral(c) {
            numeral_len += 1;
        } else if c == '、' && numeral_len > 0 {
            return Some(3);
        } else {
            break;
        }
    }
    // “1. / 1.1 ”数字编号。
    let mut parts = t.splitn(2, [' ', '　', '.']);
    let head = parts.next().unwrap_or("");
    if !head.is_empty()
        && head
            .chars()
            .all(|c| c.is_ascii_digit() || c == '.')
        && head.chars().any(|c| c.is_ascii_digit())
        && head.chars().filter(|c| *c == '.').count() <= 2
    {
        return Some(3);
    }
    None
}

/// 自动分章：返回按 start_para 排序的章节列表（end_para 已填好）。
pub fn detect_chapters(doc: &Document) -> Vec<Chapter> {
    let mut starts: Vec<(usize, u8, String)> = Vec::new();
    for (i, p) in doc.paragraphs.iter().enumerate() {
        let t = p.text.trim();
        if t.is_empty() {
            continue;
        }
        let level = match p.style {
            ParaStyle::Title => Some(1),
            ParaStyle::Heading1 => Some(1),
            ParaStyle::Heading2 => Some(2),
            ParaStyle::Heading3 => Some(3),
            _ => text_heading_level(t),
        };
        if let Some(level) = level {
            // 目录块里的“第一章 …（书页 N–M）”条目不是正文章节：已在导入时
            // 剔除目录块；这里再防一手含“书页”的行。
            if t.contains("书页") {
                continue;
            }
            starts.push((i, level, t.to_string()));
        }
    }
    if starts.is_empty() {
        return chunk_unchaptered(doc);
    }
    let last = doc.paragraphs.len().saturating_sub(1);
    starts
        .iter()
        .enumerate()
        .map(|(k, (start, level, title))| Chapter {
            title: title.clone(),
            level: *level,
            start_para: *start,
            end_para: starts
                .get(k + 1)
                .map(|(n, _, _)| n.saturating_sub(1))
                .unwrap_or(last),
        })
        .collect()
}

/// 认不到任何标题：按空行 + 字数阈值切自然段组，标为“未分章”。
fn chunk_unchaptered(doc: &Document) -> Vec<Chapter> {
    let mut chapters = Vec::new();
    let mut start = 0usize;
    let mut chars = 0usize;
    let mut group_no = 1usize;
    for (i, p) in doc.paragraphs.iter().enumerate() {
        chars += p.char_count();
        let at_blank = p.text.trim().is_empty();
        if at_blank && chars >= UNCHAPTERED_GROUP_CHARS && i > start {
            chapters.push(Chapter {
                title: format!("第 {group_no} 组（未分章）"),
                level: 1,
                start_para: start,
                end_para: i,
            });
            group_no += 1;
            start = i + 1;
            chars = 0;
        }
    }
    if start < doc.paragraphs.len() {
        chapters.push(Chapter {
            title: format!("第 {group_no} 组（未分章）"),
            level: 1,
            start_para: start,
            end_para: doc.paragraphs.len().saturating_sub(1),
        });
    }
    chapters
}

/// 文本形态的表格行：含“ | ”分隔、至少两格非空、整行不太长。
fn is_text_table_row(text: &str) -> bool {
    let cells: Vec<&str> = text.split('|').map(|c| c.trim()).collect();
    cells.len() >= 2
        && cells.iter().filter(|c| !c.is_empty()).count() >= 2
        && text.chars().count() <= 200
}

/// 文本形态表格：连续的表格行成一块（每块一个节点）。
/// 单独一行“甲 | 乙”常是正文里的对照写法，不算表格，至少两行才成表。
fn detect_text_tables(doc: &Document) -> Vec<StructureMarker> {
    let mut markers = Vec::new();
    let mut i = 0;
    while i < doc.paragraphs.len() {
        if is_text_table_row(doc.paragraphs[i].text.trim()) {
            let start = i;
            let mut summary = doc.paragraphs[i].text.trim().to_string();
            let mut rows = 0;
            while i < doc.paragraphs.len() && is_text_table_row(doc.paragraphs[i].text.trim()) {
                rows += 1;
                i += 1;
            }
            if rows < 2 {
                continue;
            }
            if summary.chars().count() > 40 {
                summary = summary.chars().take(40).collect();
                summary.push('…');
            }
            markers.push(StructureMarker {
                para_index: start,
                kind: NodeKind::Table,
                summary,
            });
        } else {
            i += 1;
        }
    }
    markers
}

/// 把分章与图表节点写进文档：先算章节，再合并导入器标记与文本表格检测，
/// 按段落位置排序，补章节名与编号。
pub fn attach_structure(doc: &mut Document, mut markers: Vec<StructureMarker>) {
    doc.chapters = detect_chapters(doc);
    markers.extend(detect_text_tables(doc));
    markers.sort_by_key(|m| m.para_index);
    markers.dedup_by(|b, a| b.para_index == a.para_index && b.kind == a.kind);
    let mut table_no = 0usize;
    let mut image_no = 0usize;
    doc.nodes = markers
        .into_iter()
        .enumerate()
        .map(|(k, m)| {
            let (title, chapter) = match m.kind {
                NodeKind::Table => {
                    table_no += 1;
                    (format!("表格 {table_no}"), chapter_of(&doc.chapters, m.para_index))
                }
                NodeKind::Image => {
                    image_no += 1;
                    (format!("图片 {image_no}"), chapter_of(&doc.chapters, m.para_index))
                }
            };
            ReviewNode {
                id: format!("node-{}", k + 1),
                chapter,
                title,
                summary: m.summary,
                para_index: m.para_index,
                kind: m.kind,
            }
        })
        .collect();
}

fn chapter_of(chapters: &[Chapter], para_index: usize) -> String {
    chapters
        .iter()
        .rev()
        .find(|c| para_index >= c.start_para)
        .map(|c| c.title.clone())
        .unwrap_or_else(|| "全文".to_string())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::model::Paragraph;

    fn doc_of(texts: &[(&str, ParaStyle)]) -> Document {
        Document::new(
            "t",
            texts
                .iter()
                .map(|(t, s)| Paragraph {
                    text: t.to_string(),
                    style: *s,
                })
                .collect(),
        )
    }

    #[test]
    fn chapters_from_styles_and_text() {
        let doc = doc_of(&[
            ("马克思主义基本原理", ParaStyle::Heading1),
            ("导论", ParaStyle::Heading2),
            ("正文", ParaStyle::Body),
            ("第一章 辩证唯物论", ParaStyle::Heading2),
            ("正文", ParaStyle::Body),
            ("第二章 唯物辩证法", ParaStyle::Body),
            ("正文", ParaStyle::Body),
        ]);
        let chs = detect_chapters(&doc);
        assert_eq!(chs.len(), 4);
        assert_eq!(chs[0].level, 1);
        assert_eq!(chs[1].title, "导论");
        assert_eq!(chs[2].start_para, 3);
        assert_eq!(chs[2].end_para, 4);
        assert_eq!(chs[3].title, "第二章 唯物辩证法");
        assert_eq!(chs[3].end_para, 6);
    }

    #[test]
    fn merged_chapter_ranges() {
        // “第七～八章”这种合并写法也要认成章。
        let doc = doc_of(&[("第七～八章 “三个代表”重要思想和科学发展观", ParaStyle::Body)]);
        let chs = detect_chapters(&doc);
        assert_eq!(chs.len(), 1);
        assert_eq!(chs[0].level, 2);
    }

    #[test]
    fn numbered_and_cn_sections() {
        let doc = doc_of(&[
            ("一、辩证唯物论", ParaStyle::Body),
            ("正文", ParaStyle::Body),
            ("1. 物质的定义", ParaStyle::Body),
            ("正文", ParaStyle::Body),
        ]);
        let chs = detect_chapters(&doc);
        assert_eq!(chs.len(), 2);
        assert!(chs.iter().all(|c| c.level == 3));
    }

    #[test]
    fn body_starting_with_di_does_not_split() {
        // 正文“第一章的内容是……”太长，不当标题。
        let long = "第一章的内容是非常丰富的，需要从多个方面来理解和把握它的基本精神和主要内容。";
        let doc = doc_of(&[(long, ParaStyle::Body), ("正文", ParaStyle::Body)]);
        assert!(detect_chapters(&doc).iter().any(|c| c.title.contains("未分章")));
    }

    #[test]
    fn unchaptered_fallback_chunks() {
        let mut texts: Vec<(String, ParaStyle)> = Vec::new();
        for i in 0..12 {
            texts.push(("正文内容".repeat(200), ParaStyle::Body));
            texts.push((String::new(), ParaStyle::Body));
            let _ = i;
        }
        let doc = Document::new(
            "t",
            texts
                .iter()
                .map(|(t, s)| Paragraph {
                    text: t.clone(),
                    style: *s,
                })
                .collect(),
        );
        let chs = detect_chapters(&doc);
        assert!(chs.len() >= 2, "chapters={}", chs.len());
        assert!(chs[0].title.contains("未分章"));
    }

    #[test]
    fn text_table_rows_grouped() {
        let doc = doc_of(&[
            ("正文", ParaStyle::Body),
            ("表达权 | 对于一个国家各方面的发展具有基础性作用", ParaStyle::Body),
            ("监督权 | 保障公民权利的重要手段", ParaStyle::Body),
            ("正文", ParaStyle::Body),
        ]);
        let markers = detect_text_tables(&doc);
        assert_eq!(markers.len(), 1);
        assert_eq!(markers[0].para_index, 1);
        assert_eq!(markers[0].kind, NodeKind::Table);
    }

    #[test]
    fn politics_doc_chapters_and_nodes() {
        let path = concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../../assets/samples/考研政治核心背诵笔记-背诵部分.docx"
        );
        let mut doc = crate::import::parse_docx(path).expect("解析政治笔记失败");
        attach_structure(&mut doc, Vec::new());
        let parts = doc.chapters.iter().filter(|c| c.level == 1).count();
        let chapters = doc.chapters.iter().filter(|c| c.level == 2).count();
        eprintln!(
            "politics: parts={parts} chapters={chapters} level3={} nodes={} total_chapters={}",
            doc.chapters.iter().filter(|c| c.level == 3).count(),
            doc.nodes.len(),
            doc.chapters.len()
        );
        for n in &doc.nodes {
            eprintln!("  node {} {:?} @{} [{}] {}", n.id, n.kind, n.para_index, n.chapter, n.summary);
        }
        // 已知值：5 部分、47 章（Heading1=5 除目录外、Heading2=47）。
        assert_eq!(parts, 5, "parts={parts}");
        assert_eq!(chapters, 47, "chapters={chapters}");
        // 该文档 OCR 转 Word 时表格已被压成文本行，真实表格为 0；
        // 文本表格检测（连续两行以上“甲 | 乙”）应检出百余个节点。
        assert!(
            doc.nodes.len() >= 100,
            "应检出百余个文本表格节点，实际 {}",
            doc.nodes.len()
        );
        // 章节覆盖全文、无重叠；扉页在第一章之前，第一章起点很靠前。
        assert!(doc.chapters.first().unwrap().start_para <= 5);
        assert_eq!(
            doc.chapters.last().unwrap().end_para,
            doc.paragraphs.len() - 1
        );
    }
}
