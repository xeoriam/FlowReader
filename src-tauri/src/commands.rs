//! Tauri Commands：前后端接口。重活都在 flow-core 里，这里只做薄薄一层
//! （路径解析、进度文件的读写）。

use std::collections::HashMap;
use std::fs;
use std::path::PathBuf;

use flow_core::model::Document;
use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Manager};

/// 书架上的书。内置样书（考研政治背诵笔记）已下架：文件不存在时书架为空，
/// 前端跳过该示例、不报错。
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BookInfo {
    pub id: String,
    pub title: String,
    /// 标识内置样书时前端传给 load_document 的 source 值。
    pub source: String,
    pub total_chars: usize,
    pub paragraph_count: usize,
}

pub const SAMPLE_BOOK_ID: &str = "politics-2027";
pub const SAMPLE_FILE: &str = "考研政治核心背诵笔记-背诵部分.docx";

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Progress {
    pub book_id: String,
    /// 当前行在全文切行后的下标（前端按行宽切分后对应）。
    pub line_index: usize,
    pub speed: f64,
    pub updated_at: i64,
    /// 氛围音状态（v2 §1.3：随阅读会话保存；旧进度文件缺失时为空）。
    #[serde(default)]
    pub ambience: Option<AmbienceState>,
    /// 回顾节点用户态（v4.2 §2：改名/软删除随进度保存；旧进度文件缺失时为空）。
    #[serde(default)]
    pub nodes: Vec<NodeState>,
    /// 书签（v4.3 §1：随进度保存；旧进度文件缺失时为空）。
    #[serde(default)]
    pub bookmarks: Vec<Bookmark>,
    /// 阅读记录（v4.3 §1：最近读过的章节，最多 10 条；旧进度文件缺失时为空）。
    #[serde(default)]
    pub history: Vec<HistoryEntry>,
}

/// 书签：当前段存一条，可写一句备注（与前端 Bookmark 一一对应）。
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Bookmark {
    pub id: String,
    pub para_index: usize,
    pub line_index: usize,
    /// 一句备注（空字符串 = 无备注）。
    #[serde(default)]
    pub note: String,
    pub created_at: i64,
}

/// 阅读记录条目：最近读过的章节（与前端 HistoryEntry 一一对应）。
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HistoryEntry {
    pub chapter: String,
    pub para_index: usize,
    pub line_index: usize,
    pub updated_at: i64,
}

/// 回顾节点的用户态：自定义名与软删除（与前端 NodeState 一一对应）。
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct NodeState {
    pub id: String,
    /// 自定义名（None = 用原标题）。
    #[serde(default)]
    pub custom_name: Option<String>,
    /// 软删除：保留记录，可恢复。
    #[serde(default)]
    pub deleted: bool,
}

/// 氛围音状态：已选声音及各自音量、是否全部静音。
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AmbienceState {
    #[serde(default)]
    pub sounds: Vec<AmbienceSound>,
    #[serde(default)]
    pub muted: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AmbienceSound {
    pub id: String,
    pub vol: f32,
}

/// 解析 source 对应的文件路径：
/// - "sample" / SAMPLE_BOOK_ID → 打包进 App 的样书；
/// - 其他 → 当作绝对路径直接用。
fn resolve_source(app: &AppHandle, source: &str) -> Result<PathBuf, String> {
    if source == "sample" || source == SAMPLE_BOOK_ID {
        let resource_dir = app
            .path()
            .resource_dir()
            .map_err(|e| format!("取不到资源目录：{e}"))?;
        // 资源文件在打包后的位置因平台/配置而异，逐个候选尝试。
        let candidates = [
            resource_dir.join("assets").join("samples").join(SAMPLE_FILE),
            resource_dir.join("samples").join(SAMPLE_FILE),
            resource_dir.join(SAMPLE_FILE),
        ];
        for c in candidates {
            if c.exists() {
                return Ok(c);
            }
        }
        // 开发模式兜底：按项目相对路径找（cargo run / tauri dev 时）。
        let dev = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("..")
            .join("assets")
            .join("samples")
            .join(SAMPLE_FILE);
        if dev.exists() {
            return Ok(dev);
        }
        Err(format!(
            "找不到内置样书 {}（已尝试资源目录与开发路径）",
            SAMPLE_FILE
        ))
    } else {
        let p = PathBuf::from(source);
        if p.exists() {
            Ok(p)
        } else {
            Err(format!("文件不存在：{source}"))
        }
    }
}

#[tauri::command]
pub fn load_document(app: AppHandle, source: String) -> Result<Document, String> {
    let path = resolve_source(&app, &source)?;
    flow_core::parse_file(&path).map_err(|e| e.to_string())
}

#[tauri::command]
pub fn list_library(app: AppHandle) -> Vec<BookInfo> {
    // 内置样书已下架：文件不存在时返回空书架，前端跳过该示例、不报错。
    if resolve_source(&app, SAMPLE_BOOK_ID).is_err() {
        return Vec::new();
    }
    vec![BookInfo {
        id: SAMPLE_BOOK_ID.to_string(),
        title: "2027 考研政治核心背诵笔记".to_string(),
        source: SAMPLE_BOOK_ID.to_string(),
        // 由 flow-core 实测：2015 段、67,221 字（见 crates/flow-core 测试）。
        total_chars: 67221,
        paragraph_count: 2015,
    }]
}

fn progress_path(app: &AppHandle) -> Result<PathBuf, String> {
    let dir = app
        .path()
        .app_data_dir()
        .map_err(|e| format!("取不到应用数据目录：{e}"))?;
    fs::create_dir_all(&dir).map_err(|e| format!("创建数据目录失败：{e}"))?;
    Ok(dir.join("progress.json"))
}

fn read_progress_map(app: &AppHandle) -> HashMap<String, Progress> {
    let Ok(path) = progress_path(app) else {
        return HashMap::new();
    };
    let Ok(text) = fs::read_to_string(path) else {
        return HashMap::new();
    };
    serde_json::from_str(&text).unwrap_or_default()
}

#[tauri::command]
pub fn save_progress(app: AppHandle, progress: Progress) -> Result<(), String> {
    let mut map = read_progress_map(&app);
    map.insert(progress.book_id.clone(), progress);
    let text = serde_json::to_string(&map).map_err(|e| format!("序列化进度失败：{e}"))?;
    fs::write(progress_path(&app)?, text).map_err(|e| format!("写进度文件失败：{e}"))?;
    Ok(())
}

#[tauri::command]
pub fn load_progress(app: AppHandle, book_id: String) -> Option<Progress> {
    read_progress_map(&app).remove(&book_id)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_progress() -> Progress {
        Progress {
            book_id: "politics-2027".to_string(),
            line_index: 42,
            speed: 1.2,
            updated_at: 1764940000,
            ambience: Some(AmbienceState {
                sounds: vec![AmbienceSound {
                    id: "rain".to_string(),
                    vol: 0.2,
                }],
                muted: false,
            }),
            nodes: vec![
                NodeState {
                    id: "node-1".to_string(),
                    custom_name: Some("重点表".to_string()),
                    deleted: false,
                },
                NodeState {
                    id: "node-2".to_string(),
                    custom_name: None,
                    deleted: true,
                },
            ],
        }
    }

    #[test]
    fn progress_with_nodes_round_trips() {
        let p = sample_progress();
        let text = serde_json::to_string(&p).unwrap();
        let back: Progress = serde_json::from_str(&text).unwrap();
        assert_eq!(back.book_id, p.book_id);
        assert_eq!(back.line_index, 42);
        assert_eq!(back.nodes.len(), 2);
        assert_eq!(back.nodes[0].custom_name.as_deref(), Some("重点表"));
        assert!(!back.nodes[0].deleted);
        assert!(back.nodes[1].deleted);
        assert_eq!(back.nodes[1].custom_name, None);
    }

    #[test]
    fn old_progress_without_nodes_defaults_to_empty() {
        // v4.2 之前的进度文件没有 nodes 字段：必须能读，且默认为空。
        let text = r#"{"book_id":"politics-2027","line_index":10,"speed":1.0,"updated_at":1764940000,"ambience":null}"#;
        let back: Progress = serde_json::from_str(text).unwrap();
        assert_eq!(back.nodes.len(), 0);
        assert_eq!(back.ambience, None);
    }

    #[test]
    fn node_state_defaults() {
        // 只给 id 的节点态：无自定义名、未删除。
        let n: NodeState = serde_json::from_str(r#"{"id":"node-9"}"#).unwrap();
        assert_eq!(n.custom_name, None);
        assert!(!n.deleted);
    }

    fn sample_progress_v43() -> Progress {
        let mut p = sample_progress();
        p.bookmarks = vec![Bookmark {
            id: "bm-1".to_string(),
            para_index: 10,
            line_index: 42,
            note: "高频考点".to_string(),
            created_at: 1764940000,
        }];
        p.history = vec![HistoryEntry {
            chapter: "第二章 世界的物质性及发展规律".to_string(),
            para_index: 10,
            line_index: 42,
            updated_at: 1764940000,
        }];
        p
    }

    #[test]
    fn progress_with_bookmarks_and_history_round_trips() {
        let p = sample_progress_v43();
        let text = serde_json::to_string(&p).unwrap();
        let back: Progress = serde_json::from_str(&text).unwrap();
        assert_eq!(back.bookmarks.len(), 1);
        assert_eq!(back.bookmarks[0].note, "高频考点");
        assert_eq!(back.bookmarks[0].para_index, 10);
        assert_eq!(back.history.len(), 1);
        assert_eq!(back.history[0].chapter, "第二章 世界的物质性及发展规律");
        assert_eq!(back.history[0].updated_at, 1764940000);
    }

    #[test]
    fn old_progress_without_bookmarks_or_history_defaults_to_empty() {
        // v4.3 之前的进度文件没有 bookmarks/history 字段：必须能读，且默认为空。
        let text = r#"{"book_id":"politics-2027","line_index":10,"speed":1.0,"updated_at":1764940000,"ambience":null,"nodes":[]}"#;
        let back: Progress = serde_json::from_str(text).unwrap();
        assert_eq!(back.bookmarks.len(), 0);
        assert_eq!(back.history.len(), 0);
    }

    #[test]
    fn bookmark_note_defaults_to_empty() {
        // 只给 id/位置的书签：备注默认为空字符串。
        let b: Bookmark = serde_json::from_str(
            r#"{"id":"bm-9","para_index":3,"line_index":5,"created_at":1764940000}"#,
        )
        .unwrap();
        assert_eq!(b.note, "");
    }
}
