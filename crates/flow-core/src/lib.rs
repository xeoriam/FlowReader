//! FlowReader 纯 Rust 核心：段落流模型、节拍器、导入器。
//! 不依赖 Tauri / 不依赖 UI，可在任意平台用 `cargo test` 验证。

pub mod chapters;
pub mod import;
pub mod metronome;
pub mod model;

pub use chapters::{attach_structure, detect_chapters, StructureMarker};
pub use import::{parse_docx, parse_file, parse_markdown, parse_txt, ImportError};
pub use metronome::{line_duration_secs, DEFAULT_WPM};
pub use model::{Document, Line, ParaStyle, Paragraph};
