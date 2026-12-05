//! 节拍器：行停留时间 = 行字数 / (WPM × 倍速) × 60 秒。
//! 标点处额外停顿：句号类（。！？；）+0.3s，逗号类（，、）+0.15s。
//! 节拍器只决定“现在该读到第几行”，渲染层只负责“把这一行画出来”。

/// 默认语速：220 字/分钟（中速档）。
pub const DEFAULT_WPM: f64 = 220.0;

/// 最短停留 0.4s，避免极短行一闪而过；最长停留 30s，避免长行卡住。
const MIN_SECS: f64 = 0.4;
const MAX_SECS: f64 = 30.0;

/// 计算一行应停留的秒数。`line` 为行文本（不含换行符）。
pub fn line_duration_secs(line: &str, wpm: f64, speed: f64) -> f64 {
    let wpm = if wpm > 0.0 { wpm } else { DEFAULT_WPM };
    let speed = if speed > 0.0 { speed } else { 1.0 };
    let chars = line.chars().count() as f64;
    let base = chars / (wpm * speed) * 60.0;
    let mut pause = 0.0;
    for ch in line.chars() {
        match ch {
            '。' | '！' | '？' | '；' => pause += 0.3,
            '，' | '、' => pause += 0.15,
            _ => {}
        }
    }
    (base + pause).clamp(MIN_SECS, MAX_SECS)
}

/// 按倍速换算字/分钟（前端倍速滑杆旁显示用）。
pub fn wpm_at_speed(base_wpm: f64, speed: f64) -> f64 {
    base_wpm * speed
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn base_duration() {
        // 22 字，220wpm，1.0× → 6.0s
        let d = line_duration_secs(&"字".repeat(22), 220.0, 1.0);
        assert!((d - 6.0).abs() < 1e-6, "got {d}");
    }

    #[test]
    fn speed_halves_duration() {
        let d1 = line_duration_secs(&"字".repeat(22), 220.0, 1.0);
        let d2 = line_duration_secs(&"字".repeat(22), 220.0, 2.0);
        assert!((d1 - 2.0 * d2).abs() < 1e-6, "{d1} vs {d2}");
    }

    #[test]
    fn punctuation_pause() {
        let plain = line_duration_secs(&"字".repeat(10), 220.0, 1.0);
        let dotted = line_duration_secs(&format!("{}。，", "字".repeat(8)), 220.0, 1.0);
        assert!((dotted - plain - 0.45).abs() < 1e-6, "{dotted} vs {plain}");
    }

    #[test]
    fn clamps() {
        assert!(line_duration_secs("", 220.0, 1.0) >= MIN_SECS);
        assert!(line_duration_secs(&"字".repeat(10000), 220.0, 0.5) <= MAX_SECS);
    }
}
