# FlowReader — Native Android (Kotlin + Jetpack Compose) — Architecture & Spec

**Status:** Authoritative spec + architecture for the native rebuild. Derived 2026-12-07 from a full read of the reference preview `flow-reader-clean-push/preview-app/index.html` (FlowReader 4.3 preview, 173,004 bytes, 2,316 lines, single inline `<script>`). The preview is the UI truth: **keep the UI identical — same layout, colors, controls, wording. Do not redesign.**

**What this doc is / is not:** This is the spec and architecture. It contains **no Kotlin UI code** (a separate agent implements it). It documents only the preview's own sounds (meow / creak / ambience). It does **not** cover the blocked v5.0 8-sound UI-SFX system or the `motion.ts` system — do not build those.

**App identity**

| Field | Value |
|---|---|
| App name | FlowReader |
| Package | `com.flowreader.app` |
| minSdk | 26 (Android 8.0) |
| targetSdk | 34 |
| compileSdk | 34 |
| Language / UI | Kotlin + Jetpack Compose (Material 3, custom theme — see §6) |
| Sample book | `docs/sample-book.json` (chapters 2–3 excerpts only; see §10) |

**Why minSdk 26:** `TextToSpeech.UtteranceProgressListener.onRangeStart()` (word-level TTS callbacks used for focus sync) requires API 26. `MediaSession` / `MediaStyle` notification and DataStore are also clean at 26.

---

## 1. Screen map & navigation

Single-activity app (`MainActivity`), Compose Navigation (`androidx.navigation:navigation-compose`). Four destinations; there is **no separate Settings screen** — settings live in the Reader dock panels (exactly as in the preview).

| Destination | Route | Preview equivalent |
|---|---|---|
| Splash | `splash` (start destination, ~1.5 s, then auto-advances) | `.splash` overlay inside the phone frame |
| Home | `home` | `#view-home` |
| Reader | `reader?bookId={id}&chapter={n}&para={p}` | `#view-reader` |
| Minimal (mode, not a route) | Reader with `minimalMode=true` state | `.phone.minimal` + `.minimal-stage` |

Navigation rules (from the preview):
- Splash → Home automatically after ~1.68 s; tap anywhere skips immediately.
- Home → Reader: "开始流动阅读" CTA (resumes last history position if any, and starts playing), any chapter row, bottom-nav "阅读" tab, and the three shortcut cards (环境音库 / 内置语音 / 极简模式 open the Reader with the corresponding panel/minimal mode already open).
- Reader → Home: top-bar back button (pauses first, then updates the hero with last-read position). The end-card "回到目录" button does the same.
- Bottom tab bar (Home only): 首页 / 阅读 / 导入 / 我的. **Only 首页 and 阅读 navigate in the preview; 导入 opens the file picker; 我的 has no handler at all** (see §9 Ambiguity A1). Keep that behaviour; do not invent a Profile screen.
- The preview is a phone frame inside a desktop page; on Android there is no side panel. The desktop side panel (`.side`, shown ≥980 px, "让文字自己流动——免手翻页。" + 5 feature bullets) is **web-preview chrome, not app UI — do not implement it**.

### 1.1 Splash

- Full-screen, background `#FBF2DC`, centered column: pixel-block wooden lattice window (252×280 dp equivalent), "FlowReader" wordmark (21 sp, weight 900, letter-spacing 0.14 em, "Reader" in accent), hint "轻点任意处跳过" / "Tap anywhere to skip" (12 sp, `#8A7A5C`).
- Window: drawn with **pixel blocks** (the preview builds it from a 36×40 grid of chunky rects — sky `#A5DFF7`/`#CDEFFB`, sun `#FFC93C`, clouds white, hills `#8CCB68`/`#66B44A`/`#4E9A3D`, frame `#6B4423`/`#9C6B34`/`#C08A48`, plus a pixel Siamese cat image at the bottom, `assets/splash-cat.png` 91 KB / `.webp` 7.4 KB — reuse the PNG/WebP asset as-is, `image-rendering: pixelated` equivalent = nearest-neighbour scaling, no smoothing).
- Animation timeline (total ≈1.68 s, then fade-out 0.25 s):
  - 0 ms: window scales in (0.94 → 1, 0.45 s, ease-out).
  - 160 ms: casements swing open (rotateY ±103°, 0.62 s). **Creak sound at 170 ms** (`window-creak.mp3`, real recording, 0.8 s) — creak FIRST, while the window opens.
  - ~480 ms: cat "blink"/life animation (small scale/rotate wobble, 1.55 s total).
  - 600 ms: wordmark fades in; 850 ms: hint fades in.
  - **Meow at 950 ms** (`kitten-meow.mp3`, real recording, 0.507 s) — only after the window is open.
  - 1320 ms: fade-out begins; 1680 ms: splash removed.
- Tap anywhere: play creak + meow immediately (if not already played), fade out in 0.16 s, go Home.
- "重播开屏动画 · 带声音" button on Home replays the full splash with sound (a tap is a user gesture, so audio is allowed). On Android this is a full-screen overlay composable re-shown from Home, not a navigation.
- `prefers-reduced-motion` equivalent: if the system animator duration scale is off / accessibility "remove animations" is on, skip the casement animation and shorten to ~0.25 s fade. (Preview behaviour; keep parity.)
- Audio note: on first cold launch, media playback before any user gesture may be blocked by the OS audio focus rules in the web preview; on Android, `MediaPlayer` started from `onCreate` is allowed — play both sounds on schedule. If audio focus is lost, re-arm so a later tap still plays them in order.

### 1.2 Home

Layout (top to bottom, scrollable column, 16 dp horizontal padding, 12 dp gaps):
1. **Header** (22 dp top): left — date line "12月5日 · 星期六" / "Saturday, Dec 5" (13 sp, medium, `#6F6F78`), then greeting "晚上好，\n继续背诵吧" / "Good evening —\nlet's keep memorizing" (26 sp, weight 900, −0.02 em). Right — avatar circle 40 dp, black background, white "F", 15 sp weight 900. **The date is hard-coded in the preview** (see A2); on Android compute the real date, formatted per locale, weekday included.
2. **Hero card** (black `#17171A`, 28 dp radius, 20 dp padding, decorative accent circle top-right): tag pill "正在读 · 背诵部分" / "Now reading · Memorization" (translucent white bg); title "2027 考研政治\n核心背诵笔记" (21 sp, 1.4 line height, max 85% width); subtitle "徐涛 主编 · 第一部分：马克思主义基本原理" (13 sp, 72% white); progress bar (7 dp, translucent white track, orange fill — starts at 2%, updates from history); meta row "尚未开始 · 0 / 2,015 段" / "Last read …" left, "约 6.7 万字" right (12 sp, 75% white); CTA button full width, accent bg, white text, 15 sp weight 900, 46 dp min height, play icon + "开始流动阅读" / "Start flowing reading" — label changes to "继续阅读" / "Continue reading" once any history exists.
3. **Replay button** (full width, white bg, 1 dp border `#ECECF0`, 14 dp radius, 44 dp min height, speaker icon in accent + "重播开屏动画 · 带声音" / "Replay opening · with sound", 13 sp weight 700).
4. **2×2 mini-card grid** (each card `#F7F7F8` bg, 24 dp radius, 18 dp padding, min height 104 dp, icon tile 34 dp rounded 11 dp + bold title 14 sp + 12 sp grey description):
   - 导入文档 / Import a document — "TXT / MD / DOCX —— 自动切分章节，图表标为复习节点" — opens file picker.
   - 环境音库 / Ambience library — "12 段 CC0 真实录音 —— 可多轨混播" — opens Reader with sound panel open.
   - 内置语音 / Built-in voices — "Kokoro（英文）+ Piper（中文），开源免费，自动切换" — opens Reader with voice panel open.
   - 极简模式 / Minimal mode — "一行流动文字，朗读同步，控制收在边缘小球里" — opens Reader in minimal mode.
5. **Section title** "章节" / "Chapters" (16 sp) + right note "导入时自动切分 · 共 47 章" / "Auto-split on import · 47 chapters" (12 sp, `#9A9AA3`).
6. **Chapter list** (rows: white bg, 1 dp border, 18 dp radius, 12×14 dp padding, min height 56 dp; number tile 38 dp, `#F7F7F8`, 12 dp radius, 13 sp weight 900; title 14 sp single-line ellipsis; subtitle 12 sp grey). Exactly four rows ship (see `sample-book.json`):
   - 01 马克思主义是关于无产阶级和人类解放的科学 — 第一章 · 36 段 — **tap opens Chapter 2** with toast "第一章不在预览中——为你打开第二章".
   - 02 世界的物质性及其发展规律 — 第二章 · 58 段 · 预览含本章 — badge "3 个节点" (accent-soft bg, accent-ink text, chart icon) — opens Chapter 2.
   - 03 认识世界和改造世界 — 第三章 · 51 段 · 预览含本章 — badge "3 个节点" — opens Chapter 3.
   - 04 人类社会及其发展规律 — 第四章 · 49 段 — **tap opens Chapter 3** with toast "第四章不在预览中——为你打开第三章".
7. **Footer** centered: "FlowReader 4.3 预览 · 示例内容为节选" / "FlowReader 4.3 preview · Sample content is excerpted" (12 sp, `#9A9AA3`).
8. **Bottom tab bar** (top border, 4 equal tabs, 46 dp min height, icon 21 dp + 11 sp label): 首页 (home icon, active = accent), 阅读 (book icon), 导入 (plus-circle icon → file picker), 我的 (person icon → no-op, see A1).

After an import, the chapter list is rebuilt from the imported book (all chapters, number tile "01"…, subtitle "第 N 章 · M 段", node badge only when that chapter has nodes > 0), the hero title becomes the imported file's base name, hero meta resets to "尚未开始 · 0 / {totalParas} 段", and the section note becomes "导入时自动切分 · 共 {N} 章".

### 1.3 Reader (normal mode)

Layout (top to bottom):
1. **Top bar** (white, bottom border, 10×12 dp padding): row — back chevron button (36 dp circle, `#F7F7F8` bg), centered title block (book chapter title 13 sp bold single-line ellipsis, e.g. "第二章 世界的物质性及其发展规律"; below it "第 1 / 15 段" / "Para 1 / 15" 11 sp grey), landscape toggle button (expand icon), minimal-mode toggle button (line+dot icon). Below the row: 3 dp progress bar (`#EFEFEF` track, orange fill, width = (currentPara+1)/totalParas, 0.5 s animation). Below that: **permanent util row** (4 equal pill buttons, 32 dp min height, 12 sp weight 700, `#F7F7F8` bg, 1 dp border): 节点 / Nodes (chart icon), 书签 / Bookmark (bookmark icon; label gains " · N" count when bookmarks exist), 定时 / Timer (clock icon; label becomes "N 分钟" / "本章结束" while active, button turns "hot" = accent border + accent-soft bg), 夜间 / Night (moon icon; active state = black bg + white text).
2. **Scroll area** (24 dp horizontal, 24 dp top, 40 dp bottom padding):
   - Chapter label "背诵部分 · 马克思主义基本原理" (12 sp, weight 700, accent, 0.08 em letter-spacing).
   - Chapter heading in English, e.g. "The Materiality of the World and the Laws of Development" (21 sp, 1.4 line height). **Note: the in-reader heading is English even in Chinese UI; the Chinese title lives in the top bar and Home list.**
   - Sub-hint "点任意段落——或任意一个词——从那里开始 · 聚焦块会随朗读在词间滑动" (12 sp grey, 22 dp bottom margin).
   - Paragraphs (see §3 for the engine): 18 sp default, line height 1.95, word spacing 0.1 em, 20 dp bottom margin, 6×8 dp inner padding, 12 dp radius. Unread: 22% opacity, translated +6 dp. Seen: 48% opacity. Current: 100% opacity, accent-soft (`#FFF3ED`) background. **Key phrases** inside a paragraph are bold + underlined with a 2 dp accent underline, 4 dp offset. English-passage paragraphs carry a small label above the text: "EN · English passage — the English voice takes over automatically" (11 sp, weight 700, accent-ink).
   - **Chart blocks** (between paragraphs): `#F7F7F8` bg, 1 dp border, 18 dp radius, 14×16 dp padding. Tag pill "Chart node" (11 sp weight 700, accent-ink on accent-soft, chart icon). Real table (white cells, 1 dp borders, header row `#EFEFEF`, 13 sp, 8×10 dp cell padding). Caption below (12 sp grey), e.g. "Table 2-1 · Division by whether thinking or being comes first — tap a node dot on the right to jump back here anytime."
   - **End card** (after last paragraph): `#F7F7F8` bg, 1 dp border, 20 dp radius, 18 dp padding, centered. Heading "本章读完啦" / "Chapter complete" (17 sp); next-chapter line (13 sp grey); primary button "下一章" / "Next chapter" (full width, accent, 15 sp weight 900, 46 dp); row "章末自动连播" / "Auto-advance at chapter end" + toggle pill "关/开" (active = black bg white text); countdown line (hidden until active): "3 秒后进入下一章 · 取消" / "Next chapter in 3s · Cancel". On the **last chapter of the preview (Ch. 3)** the card differs: heading "预览节选读完啦" / "Preview excerpt complete", text "第二、三章节选已读完 · 全书共 47 章，从这里继续", buttons "重读本章" / "Re-read this chapter" and ghost "回到目录" / "Back to contents". On the **last chapter of an imported book**: heading "全书读完啦" / "Book finished", text "整本书已读完 · 从这里继续", same two buttons.
   - End note centered: "—— 全书 2,015 段 · 47 章 ——" (13 sp, `#9A9AA3`, 18 dp top padding). After import: "—— 全书 {totalParas} 段 · {N} 章 ——".
3. **Node rail** (absolute, right 8 dp, top 110 dp, vertical column, 10 dp gaps; visible only while Reader is active and **not** in minimal mode): one 26 dp circular button per review node of the current chapter (white bg, 1 dp border, 8 dp shadow; chart icon for chart nodes, dot icon otherwise; hover/long-press tooltip = node name in a black pill). Tap scrolls to the node and sets the current paragraph to it.
4. **Control dock** (white, top border, 8×12 dp padding + bottom safe area): row 1 — round play/pause button 46 dp (accent bg, white icon, 6×16 dp orange shadow; scales to 0.96 while pressed) + speed block (label row: "流动速度" / "Flow speed" 11 sp weight 700 grey left, value "1.0×" accent weight 900 right; slider 0.5–3.0 step 0.5, default 1.0, with a value bubble above the thumb while dragging/focused, and end tick dots). Row 2 — horizontally scrollable chip row (6 dp gap, 6 dp top padding; chips: 1 dp border, `#F7F7F8` bg, 999 dp radius, 5×11 dp padding, 12 sp weight 600, 32 dp min height, 15 dp icon): 环境音 / Ambience (headphones icon; label gains " · N" when N tracks play; active = orange bg), 朗读 / Read aloud (speaker icon; active = orange bg), 语音 · 内置 / Voice · Built-in (mic icon; label reflects engine: 内置/系统), Aa · 衬线 / Aa · Serif (font chip; label reflects current font), 极简 / Minimal (line icon), 定时 / Timer (moon icon; label = "定时 · 还剩 N 分钟" while active; active = orange bg), 节点 / Nodes (chart icon).
   - **Exactly one panel open at a time**; tapping a chip toggles its panel and closes the others; tapping anywhere in the Reader outside the dock, or pressing Escape/back, closes all panels. Panels animate open (max-height transition in the preview; on Android use `AnimatedVisibility` expand/shrink, ~220 ms). Panel container: top dashed border, 10 dp top padding, max height ~460 dp, scrollable.
   - **Sound panel** ("环境音库 · 自由混播" / "Ambience library · mix freely" + right-aligned "音量" / "Volume" mini-slider 0–1 step 0.05 default 0.8): grid of 12 tiles (preview uses 4 columns in the phone; tiles: `#F7F7F8` bg, 1 dp border, 14 dp radius, 9×2×7 dp padding, min height 58 dp, 23 dp icon + 11 sp weight 600 name + 9 sp hint "真实录音 · CC0" / "Real recording · CC0"; active tile = accent-soft bg, accent border, accent-ink text). Hint text: "12 段全部来自 SpritePilot 环境音集的真实录音（CC0 1.0 公共领域——可商用，无需署名）。点按播放，可多轨叠加；首次播放后浏览器会缓存录音。" (English in i18n table).
   - **Voice panel** ("朗读语音" / "Narration voices"): engine segmented control, 2 columns — 内置引擎 / Built-in (default on) | 系统语音 / System voice. Built-in box: Chinese row — "中文 · Piper" (13 sp bold) / "zh_CN-huayan 女声 · MIT 许可 · 约 63 MB" (11 sp grey) + 试听 / Try button + 下载 / Download button (black pill; becomes "已下载" grey when done) + progress track (4 dp, hidden until downloading). English row — "英文 · Kokoro-82M" / "量化 ONNX · Apache 2.0 · 约 92 MB · 点下载会在本页加载引擎，加载后试听与英文朗读都在本页神经合成" + 试听 + 下载. Kokoro voice dropdown: Heart · 女声（美音） / Bella · 女声（美音） / Michael · 男声（美音） / Emma · 女声（英音） (default `af_heart`). Status line (11 sp, accent-ink on accent-soft, 7×10 dp padding, 10 dp radius): "当前引擎：内置 · 点英文行的「下载」可加载 Kokoro，在本页神经合成试听与英文朗读；中文试听点按即发声。" Diagnostics line (11 sp grey, bordered box): "音频诊断：待机 · 先点下方铃声自检，再点试听确认朗读". Self-check row — "声音自检" / "播放一小段铃声——先确认扬声器和媒体音量没问题" + "播放铃声" / "Play chime" button. System-voice box (hidden unless engine=system): language segmented control 3 columns — 自动识别 / Auto-detect (default) | 中文 | 英文 — plus a voice dropdown (system voices filtered by language, first option "Auto (match by paragraph language)") and "试听当前系统语音" / "Try current system voice" button. Hint paragraph (11 sp, `#9A9AA3`, 1.5 line height): full Kokoro/Piper provenance text (see i18n table in §7).
   - **Font panel**: "界面语言 · Language" heading (12 sp grey) + 2-column segmented control 中文 | English (this is the **i18n toggle**; default Chinese; persisted). "字体与字号" heading + 4-column segmented control 衬线 / Serif (default) | 无衬线 / Sans | 手写 / Hand | 圆体 / Rounded + font-size slider 16–24 step 1 default 18 (bubble shows "18px"). "夜间护眼模式" heading + 2-column segmented 白天 / Day (default) | 夜间 · 暖纸 / Night · Warm paper + button "22:00–07:00 自动切换：关" / "Auto-switch 22:00–07:00: Off" (toggles auto-switch). Hint: "夜间模式使用暖纸色背景、暖灰文字，亮度更柔和。开启自动切换后，22:00–07:00 自动进入夜间模式；手动切换优先。"
   - **Sleep panel** ("睡眠定时 · 到时自动停" / "Sleep timer · stops automatically"): 3-column segmented grid — 15 分钟 / 30 分钟 / 45 分钟 / 60 分钟 / 本章结束 / 关 (default on). Status line: "定时未开 · 到时朗读、流动与环境音都会停" or "已设定：{N} 分钟后自动停止 · 还剩 {M} 分钟——随时可改可取消" / "已设定：本章结束时自动停止". Hint: "锁屏控制走系统媒体会话：锁屏界面和耳机线控的播放 / 暂停、上一段 / 下一段都与 App 同步。"
   - **Nodes panel** ("复习节点 · 修改即时保存" / "Review nodes · edits save instantly"): one row per node of the current chapter — editable text field with the node name (rename on commit = instant save) + 删除 / Delete button; deleted nodes stay listed greyed-out (55% opacity) with name + "（已删除）" and a 恢复 / Restore button. Below: 导出 JSON / Export JSON + 导入 JSON / Import JSON buttons. Hint: "改名与删除（软删除，可恢复）都会保存。把导出的 JSON 在另一台设备导入即可恢复节点——换设备不丢失。真正的云同步将在后续版本推出。" Then "书签 · 标下来，随时跳回" heading: note text field (placeholder "给这段加个备注（可选）" / "Add a note for this paragraph (optional)") + 添加书签 / Add bookmark button; bookmark list rows (chapter short title + " · 第 N 段" + note; snippet line 11 sp grey, max 44 chars; 跳转 / Jump + 删除 / Delete buttons; empty state hint "暂无书签。读到值得回看的段落时，点顶部的书签按钮或上方按钮标下来。"). Then "阅读历史 · 点一下回到上次位置" heading: history rows (chapter title; "第 N / M 段 · HH:MM"; 继续 / Resume button; max 6 entries, most recent first; empty state hint "暂无阅读历史——开始阅读后，你的位置会保存在这里。").
5. **Toast** (black pill, white 13 sp text, centered, bottom 170 dp, max 92% width, ellipsis, 2.4 s auto-hide, fade/slide animation). All toasts in §7.

### 1.4 Reader — minimal mode

Entered from: dock chip 极简, top-bar minimal button, or Home card 极简模式. Exited from the floating-ball menu "退出极简模式".
- Normal top bar and dock are **hidden**. The normal scroll area is hidden (`visibility:hidden` in the preview — it stays in the layout, just invisible).
- **Minimal stage** (full reader area, white bg): a single horizontally scrolling line of text — all paragraphs of the current chapter concatenated with a 2.4 em separator between paragraphs. Font 22 sp (preview: 22 px; landscape 27 px / real-device landscape 25 px), line height 1.6, `nowrap`. Units: unread `#9A9AA3` → read `#6F6F78` → current = accent bg + white bold text + orange shadow. The line is centred so the focus unit sits at **38% of viewport width**; it slides with a linear transition whose duration equals the per-unit time while playing (300 ms ease otherwise). Edge fade mask (transparent → opaque over 7% at each edge). Bottom progress bar (3 dp, accent fill, width = (para + unit/paraUnits)/totalParas).
- **Floating ball** (34 dp black circle, white sliders icon, 55% opacity, shadow): default position right 10 dp, vertically centred. **Draggable**: press-and-drag anywhere (movement threshold 7 px distinguishes drag from tap); on release it **snaps to the nearest horizontal edge** (8 dp margin, vertical position kept, clamped 60 dp from top and 90 dp from bottom). Tap (no drag) opens the menu. **Auto-fade**: when the focus word slides under/near the ball, opacity drops to 13% (`faded`); otherwise 55%. Menu (white card, 1 dp border, 16 dp radius, shadow, min width 138 dp, positioned beside the ball, clamped inside the phone, flips side if the ball is on the right half): 播放 / 暂停 / Play / Pause, 朗读 / Read aloud (toggle state shown), position line "第 1 / 15 段" (+ " · 朗读同步中" / " · 朗读已开" when TTS is on), 环境音 / Ambience (exits minimal mode and opens the sound panel), 隐藏小球 / Hide ball, 退出极简模式 / Exit minimal mode. **Hide ball**: ball disappears, a 14×58 dp black edge tab (8 dp left radius, 45% opacity) appears at the right edge, vertically centred; tapping it restores the ball at its last position.
- Tap the line itself: if the menu is open, close it; otherwise toggle play/pause. Tap a word in the line: jump to that paragraph/unit and resume from there if playing.
- Minimal mode keeps the same playback/focus/TTS engine; only the presentation changes. In minimal mode the per-paragraph auto-scroll is replaced by the horizontal line transform.
- Night mode applies to the minimal stage too (warm paper background).

### 1.5 Landscape

- Trigger: top-bar landscape toggle button (not device rotation alone — the preview toggles a `landscape` class; on Android the button should request the corresponding orientation via `Activity.requestedOrientation`, and the layout must also handle a real device rotation gracefully). Toast "横屏" / "Landscape" or "竖屏" / "Portrait".
- Landscape layout: wider content area (preview: phone max-width 880 px, height 520 px; reader scroll padding 16×40 dp; home heading 22 sp; line-track 27 sp). On a real device in landscape (height ≤ 560 dp): full-screen, no radius, tighter paddings (top bar 8×14 dp, reader scroll 14×32 dp, dock 8×14 dp, home head 12×20 dp, pad 10×16 dp, line-track 25 sp).
- All controls remain available in landscape; minimal mode works in landscape as a single row (per v4.3 spec).

---

## 2. Module / file layout

```
app/
└── src/main/
    ├── AndroidManifest.xml            # MainActivity (portrait default, configChanges handled), foreground-service decl for playback
    ├── java/com/flowreader/app/
    │   ├── MainActivity.kt            # single activity, NavHost, splash overlay, orientation requests
    │   ├── FlowReaderApp.kt           # Application: Room + DataStore + TTS + audio singletons (manual DI; no Hilt needed at this size — keep it simple, one AppContainer)
    │   ├── ui/
    │   │   ├── theme/
    │   │   │   ├── Color.kt           # tokens §6 (day + night palettes)
    │   │   │   ├── Type.kt            # font families §6, sizes
    │   │   │   └── Theme.kt           # FlowReaderTheme(day/night), shapes (24/28/18/14/999 dp radii), shadows
    │   │   ├── icons/
    │   │   │   └── FlowIcons.kt       # 1.5 px-stroke line icons as ImageVector (all icons listed in §2.1)
    │   │   ├── home/
    │   │   │   ├── HomeScreen.kt      # §1.2
    │   │   │   └── HomeViewModel.kt   # hero state, chapter list, import launcher wiring
    │   │   ├── reader/
    │   │   │   ├── ReaderScreen.kt    # §1.3 scaffold: top bar + scroll + rail + dock + panels
    │   │   │   ├── ReaderViewModel.kt # playback state machine (§3), chapter switching, history/bookmarks/nodes
    │   │   │   ├── ParagraphText.kt   # per-word spans, focus highlight, tap-to-jump
    │   │   │   ├── ChartBlock.kt      # table rendering
    │   │   │   ├── EndCard.kt         # §1.3 end card + 3 s countdown
    │   │   │   ├── Dock.kt            # play button, speed slider, chips
    │   │   │   ├── panels/
    │   │   │   │   ├── SoundPanel.kt
    │   │   │   │   ├── VoicePanel.kt
    │   │   │   │   ├── FontPanel.kt   # font + size + i18n + night
    │   │   │   │   ├── SleepPanel.kt
    │   │   │   │   └── NodesPanel.kt  # nodes + bookmarks + history
    │   │   │   └── minimal/
    │   │   │       ├── MinimalStage.kt # single flowing line, 38% focus anchor, edge fade
    │   │   │       └── FloatingBall.kt # draggable ball, edge snap, menu, hide/recall tab
    │   │   ├── splash/
    │   │   │   ├── SplashScreen.kt    # §1.1
    │   │   │   └── PixelWindow.kt     # pixel-block window renderer (Canvas drawRect grid; cat bitmap)
    │   │   └── components/
    │   │       ├── FlowToast.kt       # toast host
    │   │       ├── SegmentedControl.kt# 2/3/4-column segmented buttons
    │   │       └── LivelySlider.kt    # slider with value bubble + end ticks
    │   ├── reader/
    │   │   ├── ReaderEngine.kt        # focus stepper, paragraph timing, auto-advance (§3)
    │   │   ├── Tokenizer.kt           # EN word + ZH 1–2 char segmentation (§3.1)
    │   │   └── FocusState.kt          # (chapter, paraIndex, unitIndex, playing, speed) — single source of truth
    │   ├── tts/
    │   │   ├── TtsController.kt       # Android TextToSpeech wrapper (§4)
    │   │   ├── LanguageDetector.kt    # EN vs ZH per paragraph
    │   │   └── NeuralVoices.kt        # PHASE 2 ONLY: Kokoro/Piper model download + ONNX Runtime (§4.3) — stub in v1, do not fake it
    │   ├── audio/
    │   │   ├── AmbiencePlayer.kt      # multi-track looping mix (§5.1)
    │   │   ├── SplashAudio.kt         # creak + meow (§5.2)
    │   │   └── AudioFocus.kt          # audio-focus handling
    │   ├── import/
    │   │   ├── BookImporter.kt        # file-type dispatch (TXT/MD/DOCX), SAF picker handling
    │   │   ├── DocxParser.kt          # .docx → raw text + tables (§8, parser choice)
    │   │   ├── ChapterSplitter.kt     # heading regex + table-node detection (§8)
    │   │   └── NodeJson.kt            # review-node JSON export/import (§8.3)
    │   ├── data/
    │   │   ├── model/
    │   │   │   ├── Book.kt            # Book, Chapter, Paragraph, ChartBlock, ReviewNode, Bookmark, HistoryEntry (§2.2)
    │   │   │   └── SampleBook.kt      # loads docs/sample-book.json from assets (bundled)
    │   │   ├── db/
    │   │   │   ├── AppDatabase.kt     # Room database
    │   │   │   ├── BookDao.kt / ChapterDao.kt / BookmarkDao.kt / NodeDao.kt / HistoryDao.kt
    │   │   │   └── Entities.kt
    │   │   └── store/
    │   │       └── SettingsStore.kt   # DataStore<Preferences>: language, font, size, speed, engine, night, auto-switch, auto-next, volume, sleep
    │   ├── playback/
    │   │   ├── MediaSessionManager.kt # MediaSessionCompat + MediaStyle notification (§4.4)
    │   │   └── SleepTimer.kt          # countdown + chapter-end modes (§4.5)
    │   └── util/
    │       ├── I18n.kt                # stringsZh / stringsEn maps (§7), locale helpers
    │       └── TimeFormat.kt          # HH:MM history timestamps
    ├── res/
    │   ├── raw/                       # 12 ambience mp3 + kitten-meow.mp3 + window-creak.mp3 (CC0, see §5)
    │   ├── drawable/                  # splash-cat.png (pixel cat), launcher icon (existing pixel Siamese cat)
    │   └── values/strings.xml         # keep minimal — UI strings live in I18n.kt so zh/en switch at runtime without Activity recreation
    └── assets/
        └── sample-book.json           # copy of docs/sample-book.json (bundled sample book)
```

### 2.1 Icons (all 1.5 px stroke, round caps/joins, 24×24 viewBox — line icons only, no emoji)

play, pause, headphones, speaker, mic, sliders (floating-ball icon), minimal (line + dot), chart (bar-chart in rounded square), dot, rain, waves, fire, wind, storm, cafe (cup), bird, moon, bookmark, clock, hide (eye-off), river, droplet, sun, city, roof, home, book, plus-circle, person, back-chevron, expand (landscape), replay/speaker-waves, check/close as needed. Implement as `ImageVector`s in `FlowIcons.kt`, drawn from the preview's exact SVG path data (copy the `d` attributes from the preview's `ICONS` map and the inline SVGs — do not redraw from memory).

### 2.2 Data models

```kotlin
data class Book(val id: String, val title: String, val editor: String?,
    val partLabel: String?, val totalParagraphs: Int, val totalChars: Int,
    val chapters: List<Chapter>, val isImported: Boolean, val importedAt: Long?)

data class Chapter(val id: String, val bookId: String, val index: Int,
    val titleZh: String, val titleEn: String, val shortZh: String, val shortEn: String,
    val paragraphsClaimed: Int?,          // from the book (58 for ch.2) — may differ from blocks.size in the sample
    val blocks: List<ContentBlock>, val nodes: List<ReviewNode>)

sealed interface ContentBlock {
    data class Paragraph(val id: String, val text: String,
        val keyPhrases: List<String>,     // bold + accent-underline spans
        val enNote: String?,              // "EN · English passage…" label or null
        val nodeName: String?) : ContentBlock
    data class Chart(val id: String, val tag: String, // "Chart node"
        val headers: List<String>, val rows: List<List<String>>,
        val caption: String, val nodeName: String?) : ContentBlock
}

data class ReviewNode(val id: String, val chapterId: String, val blockId: String,
    val originalName: String, var name: String, var deleted: Boolean, val isChart: Boolean)

data class Bookmark(val id: String, val bookId: String, val chapterIndex: Int,
    val paraIndex: Int, val note: String, val snippet: String, val createdAt: Long)
// snippet = paragraph text, whitespace-collapsed, first 44 chars

data class HistoryEntry(val bookId: String, val chapterIndex: Int,
    val paraIndex: Int, val time: Long)   // max 6, most-recent first; update in place per chapter

data class ReadingProgress(val bookId: String, val chapterIndex: Int,
    val paraIndex: Int, val unitIndex: Int, val updatedAt: Long)

enum class SleepMode { OFF, MIN_15, MIN_30, MIN_45, MIN_60, CHAPTER_END }
```

Persistence split (see §8.4): **Room** = books, chapters, blocks (JSON column for blocks is acceptable for v1; normalise only if queries need it), bookmarks, review nodes (incl. `deleted` flag), history, progress. **DataStore** = all settings (language, font, font size, speed, TTS engine, TTS language mode, chosen voice, Kokoro voice id, night mode + auto-switch, auto-next, ambience volume, active ambience track ids, sleep mode + end time). The preview kept imported books in `localStorage` (JSON) and nodes/bookmarks/history in memory only; the native app must persist all of it in Room — that is a deliberate, required upgrade, not a redesign (the preview's own nodes panel promises "修改即时保存" / edits save instantly).

---

## 3. Reader engine (flowing text + focus marker)

This is the heart of the app. The preview's engine is a timer-driven focus stepper layered over a word-split DOM; the native version must reproduce its observable behaviour exactly.

### 3.1 Tokenisation (focus units)

- Split each paragraph into **focus units** once, at chapter load (the preview's `splitPara`, lazy per paragraph; native: eagerly per chapter, cheap).
- English: one unit per word; trailing whitespace/punctuation attaches to the preceding word (regex equivalent of the preview's `tokenize`: `[\u4e00-\u9fff]+ | [A-Za-z0-9]+(?:[''’\-][A-Za-z0-9]+)* | \s+ | [^\w\s]`). English words must never be split mid-word and must keep visible spacing: in Compose use a `FlowRow`-like inline layout or an `AnnotatedString` with explicit spaces — **do not rely on trailing-space collapsing** (the preview had to add a `0.32 em` right margin per English unit for exactly this reason; in Compose, emit the space as its own non-focus span or as `Spacer(0.32 em)` after EN units).
- Chinese: segment by longest match against the preview's built-in 2-character word dictionary (~250 entries, e.g. 哲学, 基本, 问题, 思维, 存在, 物质, 发展, 矛盾, 实践, 真理… — copy the full list from the preview's `ZH_WORDS` string into `Tokenizer.kt`), falling back to **one character per unit**. Result: Chinese focus units are 1–2 characters, never whole sentences.
- Each unit records its **character offset** within the paragraph's plain text (`_off` in the preview) — this is what TTS `onRangeStart(charIndex)` maps back to.
- `en-note` labels are **not** tokenised and are not read aloud.

### 3.2 Focus marker & playback timing

- State: `(chapterIndex, paraIndex, unitIndex, playing, speed, ttsOn)`.
- Paragraph duration (no-TTS mode): `paraDuration = max(2200 ms, charCount × 95 ms) / speed`, where `charCount` = paragraph plain-text length. Per-unit time: `unitMs = max(28 ms, paraDuration / unitCount)`.
- Focus advance: a timer steps `unitIndex` every `unitMs` ms (preview: `setTimeout` chain; native: a coroutine `delay(unitMs)` loop in the ViewModel, cancelled on pause/seek/speed change). The current unit is rendered accent-bg + white + bold + shadow; units before it in the current paragraph render `#9A9AA3`; units after render at paragraph opacity. When the last unit is reached in **no-TTS mode**, advance to the next paragraph immediately; in **TTS mode**, wait for the utterance `onEnd` before advancing (focus rests at paragraph end).
- **TTS sync (the accurate path):** `onRangeStart(utteranceId, start, end, frame)` maps `start` → unit via the recorded offsets; a single-step driver moves the focus **one unit at a time** (26 ms interval in the preview) toward the target, never jumping, even if audio runs ahead. If `onRangeStart` is unavailable for a voice (some system voices don't emit it), fall back to the timer stepper at the paragraph's `unitMs`.
- **Auto-scroll:** in normal mode, keep the focus unit visible: if the focus unit's bounds go below (viewport bottom − 80 dp) or above (viewport top + 100 dp), smooth-scroll so the unit sits at ~35% of viewport height. On paragraph change, scroll so the paragraph top sits at ~32% of viewport height. In minimal mode, the line transform replaces scrolling (§1.4).
- **Paragraph states:** `current` (accent-soft bg, full opacity), `seen` (48% opacity), unread (22% opacity, +6 dp Y offset, animating to 0 over 0.6 s when it becomes current/seen). Opacity/offset transitions 0.6 s ease; unit highlight transition 0.18 s.
- **Tap to start:** tapping a paragraph jumps to it (`unitIndex = 0`) and, if playing, restarts TTS + focus from there. Tapping a **single word/unit** jumps to that exact unit (preview: `unitJump`). Both must work in normal and minimal modes.
- **Play/pause:** play icon toggles. Play: resume audio context, set MediaSession playbackState = playing, if TTS on speak the current paragraph, start the focus stepper, and start a 4 s interval watchdog that calls `TextToSpeech` resume while speaking (the preview's workaround for long-utterance stalls — keep an equivalent guard). Pause: stop focus timer, increment the utterance sequence (invalidates in-flight callbacks), pause ambience-shared audio, cancel TTS, MediaSession playbackState = paused.
- **Speed:** slider 0.5–3.0, step 0.5, default 1.0. Changing it while playing restarts the focus stepper immediately; TTS rate follows (`utterance.rate = speed`, clamped 0.5–2.2). The speed also scales `paraDuration` (see above). Slider shows a live value bubble while dragging/focused ("1.0×", "18px", "80%" formats per slider).

### 3.3 Chapter advance & end-of-chapter

- `advance()`: if more paragraphs remain, next paragraph (`unitIndex = 0`, re-render, scroll, speak if TTS on, restart focus). Else `onChapterEnd()`.
- `onChapterEnd()`: pause; if sleep mode is CHAPTER_END, fire the sleep finish (see §4.5) and return; otherwise smooth-scroll the end card to ~28% of viewport height; if auto-next is ON and a next chapter exists, start the **3-second countdown** (countdown text updates each second: "3 秒后进入下一章" → "2 秒后进入下一章" → "1 秒后进入下一章"; "取消" / "Cancel" button stops it); toast "本章读完 · 3 秒后自动进入下一章" / "Chapter done · next chapter starts automatically in 3s". If auto-next is OFF, toast "本章读完 · 用章末卡片进入下一章" / "Chapter done · use the card at the end for the next chapter" (or "预览节选已读完" / "Preview excerpts finished" on the last preview chapter).
- End-card "下一章" button: stop countdown, switch chapter, **start playing immediately**. "重读本章": reset to paragraph 0, scroll to top. "回到目录": pause, go Home, update hero. Auto-next toggle (in every end card, state shared): toast on/off.
- `setChapter(i)`: hide other chapters, reset `paraIndex = 0, unitIndex = 0`, rebuild the minimal line and the node rail, render, scroll to top, toast "正在读：{chapter title}" (unless silent, e.g. when called from a history/bookmark jump).
- Chapter switching also rebuilds the node rail and the nodes panel for that chapter. Node state (renames/deletes) is **per book, keyed by node id**; the preview kept it in memory per session — native persists it in Room.

### 3.4 Reading history, bookmarks, nodes (behaviour)

- **History:** on every render, if the top entry's chapter differs, unshift a new entry `{chapter, para, now}` (cap 6); else update its para/time in place. Home hero shows the top entry ("上次读到 {short} · 第 N 段 · HH:MM" + progress bar width = (para+1)/parasInChapter, min 2%). History panel rows have a 继续 / Resume button (goes to Reader at that position, closes panels). **Importing a new book clears history and bookmarks** (preview behaviour — keep it).
- **Bookmarks:** added at the current paragraph with optional note (from the panel text field, or empty from the top-bar button). Stored newest-first; snippet = paragraph text collapsed to one line, first 44 chars. Row actions: 跳转 / Jump (Reader at that position) and 删除 / Delete. Top-bar bookmark button label shows "书签 · N" when N > 0.
- **Review nodes:** sources — (a) built-in sample: the `data-node` anchors in `sample-book.json` (opening paragraph, chart block, chapter summary = 3 per chapter); (b) imported books: every chart/table group becomes a node ("Chart node N · {chapter title}"), and paragraphs are not auto-noded. Node panel: rename via text field (commit on change = instant save), soft-delete (row stays, greyed, with 恢复 / Restore), export/import JSON (see §8.3). Node rail dot tap: jump to the node's paragraph (or the chart's position) and scroll it to ~25% of viewport height.

---

## 4. TTS (read-aloud)

### 4.1 v1: Android TextToSpeech (system voices)

The preview's narration is web `speechSynthesis` with a Kokoro/Piper download layer on top; the native v1 must use **Android `TextToSpeech`** as the speaking engine, because there is no system Kokoro/Piper on Android. This matches the preview's own fallback ("引擎失败时…回退系统语音，绝不无声" — never silent).

- One `TextToSpeech` instance, created on first use (async `onInit`; queue utterances only after `SUCCESS`, language data present).
- **Language detection per paragraph** (preview `detectLang`): count Latin letters vs CJK characters; English if `latinCount > chineseCount × 0.6`, else Chinese. `en-note` paragraphs are always English. Language mode setting: 自动识别 / Auto-detect (default) | 中文 | 英文 — forces the locale when not auto.
- Voice selection: prefer the user-chosen voice (voice picker lists `tts.voices` filtered by the language mode; first entry "Auto (match by paragraph language)"); else first voice whose locale starts with the paragraph language (`zh`/`en`); else default. Set `utterance.language = Locale.CHINESE / Locale.US` accordingly and `utterance.voice` when a specific voice is chosen.
- `utterance.rate = speed` clamped to [0.5, 2.2]. Pitch 1.0 (no preview control exists — do not add one).
- Utterance lifecycle: each paragraph = one utterance with a unique id; `speakSeq` generation counter invalidates stale `onStart`/`onBoundary`/`onDone`/`onError` callbacks after pause/seek/chapter change (the preview's `speakSeq` pattern — reproduce it). `onBoundary` → `syncFocus(charIndex)` (§3.2). `onDone` → `advance()` (only if still playing and TTS on and sequence current). `onError`: if error is `canceled`/`interrupted`, do nothing; otherwise fall back to a timed advance after `paraDuration()` and surface the reason in the diagnostics line — **never go silently dead**.
- **Trial buttons** (试听 / Try): speak a fixed sample synchronously from the tap handler — Chinese: "你好，这是 FlowReader 的朗读试听。" / English: "Hello, this is a FlowReader voice preview." The preview's key fix was that `speak()` must be issued **synchronously inside the tap gesture** (wrapping it in a promise callback loses activation and goes silent on the web); on Android there is no gesture-activation rule, but keep the same discipline: call `tts.speak()` directly in the click listener, never deferred through a coroutine without cause.
- **Sound self-check** (声音自检 / 播放铃声): plays a short 3-note chime (C5–E5–G5 sine, 523.25/659.25/783.99 Hz, staggered 0.16 s, 0.38 s each, 0.22 gain) via `ToneGenerator`/`AudioTrack` — the preview synthesises this chime in WebAudio; on Android generate it the same way (do not use a recorded file; the chime is a diagnostic, not a SFX asset). Diagnostics line updates with the result ("Self-check chime played…").
- **Diagnostics line** (audio diagnosis): a persistent one-line status in the Voice panel showing: engine state, audio context state, number of system voices available, and the last event ("Trial playing…", "Narration error: …", "Kokoro failed to load…"). On Android: TTS init status, available voice count, last error. It must always say *something* — the preview's rule is "shown here, never silent".
- **Engine status line**: shows the current speaking engine, e.g. "当前发声：系统语音（点按同步发声）" / "Now speaking: system voice (spoken synchronously on tap)". In v1 the engine is always the system voice; the line must still exist and update (engine = system; built-in = "not downloaded yet", see §4.3).

### 4.2 Voice panel — engine switch

Segmented control: 内置引擎 / Built-in | 系统语音 / System voice. In v1:
- **Built-in** (default selected, matching the preview): shows the Piper/Kokoro rows with 下载 / Download buttons and progress bars. Tapping Download starts a real download (§4.3); until the model is ready, **narration still uses the system voice** and the status line says so. Trial buttons speak via the system voice until the neural engine is ready, then via the neural engine. This is exactly the preview's behaviour — do not block narration on the download.
- **System**: shows the language segmented control + system voice dropdown + "试听当前系统语音" button.
- Switching engine while playing re-speaks the current paragraph with the new engine.

### 4.3 Phase 2 (NOT v1): neural voices — Kokoro-82M + Piper

Documented here so the v1 code leaves the seam open; **do not implement in v1, do not fake it** (no silent no-op "download" buttons — the buttons must either do the real download or be honestly labelled as coming in a later version; the preview's buttons do real downloads, so v1 should implement the download + cache, and synthesis in phase 2).

- Chinese: Piper `zh_CN-huayan-medium` (~63 MB, MIT), model URL `https://huggingface.co/rhasspy/piper-voices/resolve/main/zh/zh_CN/huayan/medium/zh_CN-huayan-medium.onnx`.
- English: Kokoro-82M (`onnx-community/Kokoro-82M-v1.0-ONNX`, Apache 2.0, ~92 MB quantised), voice ids `af_heart` (default), `af_bella`, `am_michael`, `bf_emma`.
- Download: `DownloadManager` or WorkManager with progress (bytes + %), resumable, cached to internal storage / `cacheDir` (preview used the Cache API under `flowreader-voices`); button states 下载中… → 已下载 (greyed, disabled); failure → 重试 / Retry + toast "语音下载失败——已回退系统语音".
- Synthesis (phase 2): ONNX Runtime Android (`com.microsoft.onnxruntime:onnxruntime-android`), Kokoro model + voice embeddings; Piper via its ONNX model + espeak-ng phonemiser (note: Piper on Android needs the phoneme frontend — that is the known hard part; if it proves infeasible, keep Piper as download-and-cache with system-voice narration and say so). On success, English paragraphs synthesise in-app and advance on playback end, exactly like the preview's `neuralSpeak` path.
- **Do not** ship the 8 v5.0 UI SFX files or any synthesised ambience. Ambience is real recordings only (§5).

### 4.4 MediaSession / lock-screen controls

- `MediaSessionCompat` (+ `MediaStyle` notification via `MediaSessionManager`): metadata title = current chapter title, artist = "2027 Postgraduate Politics — Core Memorization Notes · ed. Xu Tao" (after import: imported book title), album = "FlowReader flowing reading". Playback state mirrors `playing`.
- Actions: play → `play()`; pause → `pause()`; **previous track → previous paragraph** (if `paraIndex > 0`: para−1, re-render, scroll, speak + focus if playing); **next track → next paragraph** (same, para+1). This is the preview's `previoustrack`/`nexttrack` mapping — paragraphs, not chapters.
- Headphone/remote play/pause must stay in sync with the app. Playback continues in the background while the screen is off; use a foreground service (`mediaPlayback` type) while playing or while TTS/ambience is active, so the OS does not kill playback. The sleep timer (§4.5) stops playback and releases the service.

### 4.5 Sleep timer

- Modes: 15 / 30 / 45 / 60 minutes, 本章结束 / Stop at chapter end, 关 / Off (default). Single-select segmented grid (3 columns × 2 rows) in the Sleep panel.
- Timed mode: `sleepEnd = now + minutes`; tick every 1 s updating the remaining-minutes labels (dock chip "定时 · 还剩 N 分钟", top-bar util "N 分钟", status line "已设定：N 分钟后自动停止 · 还剩 M 分钟——随时可改可取消"). On fire: `pause()` (stops narration + flow), then `sleepFinish()`: fade ambience out over 1.5 s (15 steps × 100 ms, linear volume ramp to 0, then pause each track), clear the timer, mode = off, toast "睡眠定时到时 · 全部已停止，明天见" / "Sleep timer fired · everything stopped. See you tomorrow".
- Chapter-end mode: no countdown; when `onChapterEnd()` runs, `sleepFinish("本章读完 · 睡眠定时已停止一切，明天见" / "Chapter finished · sleep timer stopped everything. See you tomorrow")` instead of showing the end card / auto-next. The end-card countdown must not start.
- Changing mode or tapping 关 cancels any running timer. Timer state is a setting (persist mode + end time in DataStore so it survives rotation; a timed sleep does not need to survive process death — on restart, restore mode = off and note it in the report if the implementing agent chooses otherwise; see A7).
- Sleep UI states: chip + top-bar util show "hot" styling (accent border + accent-soft bg) while any mode is active.

---

## 5. Audio assets & ambience

### 5.1 Ambience library — 12 real recordings, CC0

Source of truth: `flow-reader-clean-push/static/sounds/SOURCES.md` + the 14 files in `preview-app/assets/sounds/`. **All 12 ambience tracks are the SpritePilot set (CC0 1.0 Universal, public domain, commercial use OK, no attribution required).** Each is 317,996 bytes, 13.2 s, seamless-looping. Copy the 12 files into `app/src/main/res/raw/` (or `assets/sounds/`) from `preview-app/assets/sounds/`:

| # | File | Chinese name | English name | Icon | SpritePilot original |
|---|---|---|---|---|---|
| 1 | `rain.mp3` | 雨声 | Rain | rain | Rain — steady rain on leaves and ground |
| 2 | `ocean.mp3` | 海浪 | Ocean waves | waves | Ocean — waves onto a sandy beach |
| 3 | `campfire.mp3` | 篝火 | Campfire | fire | Campfire — crackling fire |
| 4 | `wind.mp3` | 风声 | Wind | wind | Wind — strong wind through trees |
| 5 | `forest.mp3` | 林间鸟鸣 | Forest birds | bird | Forest — peaceful forest with birds |
| 6 | `river.mp3` | 溪流 | Stream | river | River — stream over rocks |
| 7 | `cave.mp3` | 洞穴滴水 | Cave drips | droplet | Cave — water dripping, echoing |
| 8 | `night.mp3` | 夏夜 | Summer night | moon | Night — crickets on a calm night |
| 9 | `desert-wind.mp3` | 荒漠风声 | Desert wind | sun | Desert wind — dry wind over sand |
| 10 | `city-night.mp3` | 城市夜晚 | City night | city | City at night — distant traffic |
| 11 | `dungeon.mp3` | 地穴滴水 | Dungeon drips | droplet | Dungeon — dripping water, low draft |
| 12 | `rain-roof.mp3` | 屋檐雨声 | Rain on eaves | roof | Rain on a roof — pattering on wood |

- **Not** in the preview's ambience grid (do not add): `cafe.mp3` (archive.org, Public Domain Mark 1.0) and `storm.mp3` (archive.org, CC0) exist in `static/sounds/` but are **not** shipped in `preview-app/assets/sounds/` and are **not** in the 12-tile grid. Do not include them in v1; they are documented here only so nobody "discovers" them as missing.
- Playback: one `MediaPlayer` (or ExoPlayer) per active track, `isLooping = true`, **multi-track mixing allowed** — tapping a tile toggles that track; multiple can play at once. Fade-in on start (0 → target volume over ~0.5 s, 12 steps × 40 ms in the preview). Master volume slider 0–1 (default 0.8) scales all active tracks live. Chip label shows "环境音 · N" while N > 0 and turns orange.
- Looping: the MP3s have small encoder padding at the seam; the preview used dual-source crossfading to hide it. On Android, `MediaPlayer.setLooping` will expose a faint seam; acceptable for v1 — note it as a known limitation, or use ExoPlayer with a `LoopingMediaSource` + short crossfade in phase 2. Do not re-encode the files.
- **No synthesised ambience.** The v4.1 rule stands: white/pink/brown noise and synthesised cafe/thunderstorm were removed; only real recordings ship.

### 5.2 Splash sounds (real recordings, CC0)

- `window-creak.mp3` — "wooden door creak8" by Alpaca_Audio (Freesound, CC0 1.0), preview trims to 0.17–0.97 s with 20 ms fade-in / 150 ms fade-out. **Discrepancy found:** `SOURCES.md` lists the trimmed file as 8,757 bytes, but `preview-app/assets/sounds/window-creak.mp3` is 9,693 bytes — the shipped file may be a different trim. Use the shipped file as-is; trim at playback (start at 0.17 s, stop at 0.97 s) to match the preview's timing. Volume 0.9.
- `kitten-meow.mp3` — "tiny meow" by Ineedfreesoundeffectspls (Freesound, CC0 1.0), 0.507 s, 5,448 bytes, used as-is. Volume 1.0.
- Playback: `MediaPlayer` (or `SoundPool`) with `play()` + `seekTo` for the creak trim. Order is fixed: creak at 170 ms, meow at 950 ms (see §1.1).

---

## 6. Theming — Clean Light & Bento Grid

**Do not redesign.** Tokens copied verbatim from the preview's `:root` and `.phone.night` overrides.

### 6.1 Day palette

| Token | Value | Use |
|---|---|---|
| `--bg` | `#F2F2F4` | App background behind cards |
| `--surface` | `#FFFFFF` | Phone/card surface, top bar, dock, tab bar |
| `--surface2` | `#F7F7F8` | Mini cards, icon buttons, chips, chart blocks, end card |
| `--surface3` | `#EFEFEF` | Progress tracks, table header row, "downloaded" button |
| `--ink` | `#17171A` | Primary text, hero card bg, avatar bg, active chip bg |
| `--ink2` | `#6F6F78` | Secondary text |
| `--ink3` | `#9A9AA3` | Tertiary text, unread focus units |
| `--line` | `#ECECF0` | Borders, dividers |
| `--accent` | `#FF7A45` | **Primary accent** (buttons, focus highlight, progress fill, active states) |
| `--accent-soft` | `#FFF3ED` | Current-paragraph bg, active sound tile, hot util button |
| `--accent-ink` | `#B4532A` | Text on accent-soft |
| `--green` | `#0E9F6E` | (Defined in preview; no visible use found — keep the token, do not invent a use) |
| `--shadow` | `0 20px 60px rgba(0,0,0,.10), 0 2px 10px rgba(0,0,0,.05)` | Phone/card elevation |

### 6.2 Night (eye-care) palette — `.phone.night`

| Token | Value |
|---|---|
| `--bg` | `#EADFC6` |
| `--surface` | `#F5EFE0` (**warm paper** — the defining night colour) |
| `--surface2` | `#EFE5CC` |
| `--surface3` | `#E2D3AF` |
| `--ink` | `#3B332A` |
| `--ink2` | `#7C705C` |
| `--ink3` | `#A79A80` |
| `--line` | `#DECFAC` |
| `--accent-soft` | `#FBEEDC` |
| `--shadow` | `0 20px 60px rgba(90,70,25,.20), 0 2px 10px rgba(90,70,25,.08)` |
| `--accent` | unchanged `#FF7A45` |

Night overrides: tab bar, reader top bar, dock, chapter rows, mini-menu, node dots → `#FBF6E9`; chart table cells → `#FBF6E9`, header cells → `#EFE5CC`; hero card → `#4A3F30`; end-card toggle → `#FBF6E9`.

### 6.3 Night-mode logic

- Manual toggle (top-bar util button or Font panel segmented 白天/夜间) sets `nightManual: Boolean?` — manual always wins.
- Auto-switch button ("22:00–07:00 自动切换：关/开"): when ON, clears the manual override (`nightManual = null`) and night is active when the local hour is ≥ 22 or < 7; re-evaluated every 60 s while the app is open. When OFF, manual state (default day) applies.
- Persist `nightManual` + `nightAuto` in DataStore.

### 6.4 Typography & shape

- Font family: system sans (`system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", sans-serif`) — on Android use the system default sans (`FontFamily.Default`). **Reader font options** (Font panel segmented control, applied to paragraphs, chapter heading, and the minimal line): 衬线 / Serif → `FontFamily.Serif` (preview: Georgia/"Times New Roman"); 无衬线 / Sans → system sans (default `""` = no class); 手写 / Hand → preview uses `"Segoe Print","Bradley Hand","Comic Sans MS", cursive` — **no equivalent exists on Android; use a handwriting-style font only if one is bundled, otherwise fall back to a cursive system font and note it (see A6)**; 圆体 / Rounded → `FontFamily` with rounded system font if available, else system sans.
- Base sizes: home greeting 26 sp/900/−0.02 em; hero title 21 sp; body paragraphs **18 sp default** (slider 16–24, step 1); minimal line 22 sp (25 sp real-device landscape, 27 sp preview-landscape); chapter heading 21 sp; top-bar title 13 sp; dock label 11 sp; chips 12 sp; tab labels 11 sp.
- Line heights: paragraphs 1.95; hero title / chapter heading 1.4; greeting 1.3.
- Radii: cards 24 dp, hero 28 dp, chapter rows 18 dp, chart blocks 18 dp, end card 20 dp, chips/pills 999 dp (fully rounded), icon buttons 50% (circles), number tiles 12 dp, sliders' thumbs 16 dp circle with 1.5 dp accent border + white fill.
- Icons: 1.5 dp stroke, round caps/joins, sizes — tab 21 dp, icon-btn 18 dp, play 20 dp, chip 15 dp, mini 19 dp, sound-tile 23 dp, mini-ball/menu 16 dp, node-dot 13 dp, chapter node badge 11 dp, replay 16 dp.
- Shadows: play button `0 6px 16px rgba(255,122,69,.30)`; focus unit `0 3px 10px rgba(255,122,69,.35)`; phone/card `var(--shadow)` above; node dots `0 2px 8px rgba(0,0,0,.08)`.
- Reduced motion: if the system animator scale is off, disable the paragraph/focus/toast/panel transitions (preview: `prefers-reduced-motion` media query zeroes them).

---

## 7. i18n — full string table (zh default, en toggle)

The toggle lives in the Font panel ("界面语言 · Language": 中文 | English). Default **Chinese**. Persisted (`flowreader-lang` in the preview's localStorage → DataStore `ui_language` on Android). **Reading content is never translated** — only UI chrome. Chapter titles have both forms in the data (see `sample-book.json`); the reader heading stays English in both UI languages (preview behaviour).

The complete table below is transcribed from the preview's `I18N` map plus the dynamic strings built with `T()` in code. Every key must exist in both languages; where the preview builds a string dynamically (e.g. "还剩 N 分钟"), the pattern is given.

| Key / context | 中文 (zh) | English (en) |
|---|---|---|
| splash.hint | 轻点任意处跳过 | Tap anywhere to skip |
| side.* | (desktop side panel — **do not implement**; strings listed in §9 for completeness only) | |
| home.date | 12月5日 · 星期六 (hard-coded in preview; Android: real date) | Saturday, Dec 5 |
| home.hi1 / hi2 | 晚上好，/ 继续背诵吧 | Good evening — / let's keep memorizing |
| hero.tag | 正在读 · 背诵部分 | Now reading · Memorization |
| hero.h3a / h3b | 2027 考研政治 / 核心背诵笔记 | 2027 Postgraduate Politics / Core Memorization Notes |
| hero.p | 徐涛 主编 · 第一部分：马克思主义基本原理 | Edited by Xu Tao · Part 1: Fundamentals of Marxism |
| hero.chars | 约 6.7 万字 | ≈ 67,000 chars |
| hero.cta / continue | 开始流动阅读 / 继续阅读 | Start flowing reading / Continue reading |
| hero.meta (not started) | 尚未开始 · 0 / 2,015 段 | Not started · 0 / 2,015 paras |
| hero.meta (history) | 上次读到 {short} · 第 N 段 · HH:MM | Last read {short} · para N · HH:MM |
| home.replay | 重播开屏动画 · 带声音 | Replay opening · with sound |
| card.import.b / s | 导入文档 / TXT / MD / DOCX —— 自动切分章节，图表标为复习节点 | Import a document / TXT / MD / DOCX — auto-split into chapters, charts flagged as nodes |
| card.sound.b / s | 环境音库 / 12 段 CC0 真实录音 —— 可多轨混播 | Ambience library / 12 CC0 real recordings — mix several at once |
| card.tts.b / s | 内置语音 / Kokoro（英文）+ Piper（中文），开源免费，自动切换 | Built-in voices / Kokoro (English) + Piper (Chinese), open-source & free, auto-switching |
| card.min.b / s | 极简模式 / 一行流动文字，朗读同步，控制收在边缘小球里 | Minimal mode / One flowing line of text, read-along sync, controls in the edge ball |
| home.chapters / s | 章节 / 导入时自动切分 · 共 47 章 | Chapters / Auto-split on import · 47 chapters |
| ch1.t / s | 马克思主义是关于无产阶级和人类解放的科学 / 第一章 · 36 段 | Marxism: the science of proletarian and human liberation / Chapter 1 · 36 paras |
| ch2.t / s | 世界的物质性及其发展规律 / 第二章 · 58 段 · 预览含本章 | The materiality of the world and its laws of development / Chapter 2 · 58 paras · In preview |
| ch3.t / s | 认识世界和改造世界 / 第三章 · 51 段 · 预览含本章 | Knowing and transforming the world / Chapter 3 · 51 paras · In preview |
| ch4.t / s | 人类社会及其发展规律 / 第四章 · 49 段 | Human society and its laws of development / Chapter 4 · 49 paras |
| nodes3 | 3 个节点 | 3 nodes |
| home.foot | FlowReader 4.3 预览 · 示例内容为节选 | FlowReader 4.3 preview · Sample content is excerpted |
| tab.home / read / import / me | 首页 / 阅读 / 导入 / 我的 | Home / Read / Import / Profile |
| util.nodes / night | 节点 / 夜间 | Nodes / Night |
| util.bookmark (+count) | 书签 / 书签 · N | Bookmark / Bookmark · N |
| util.sleep (idle/active) | 定时 / N 分钟 / 本章结束 | Timer / N min / Chapter end |
| rd.label | 背诵部分 · 马克思主义基本原理 | Memorization · Fundamentals of Marxism |
| rd.sub | 点任意段落——或任意一个词——从那里开始 · 聚焦块会随朗读在词间滑动 | Tap any paragraph — or any single word — to start there · the focus block glides across the words as it plays |
| para counter | 第 N / M 段 | Para N / M |
| ec.done / next / nextbtn | 本章读完啦 / 下一章：第三章 认识世界和改造世界 · 7 段预览节选 / 下一章 | Chapter complete / Next: Chapter 3 · Knowing and Transforming the World · 7-paragraph preview excerpt / Next chapter |
| ec.auto / cancel | 章末自动连播 / 取消 | Auto-advance at chapter end / Cancel |
| ec.countdown | N 秒后进入下一章 | Next chapter in Ns / "Ns to the next chapter" |
| ec.note | —— 全书 2,015 段 · 47 章 —— | — 2,015 paragraphs · 47 chapters in full — |
| ec2.done / p / reread / home | 预览节选读完啦 / 第二、三章节选已读完 · 全书共 47 章，从这里继续 / 重读本章 / 回到目录 | Preview excerpt complete / You've finished the excerpts of Chapters 2 and 3 · the full book has 47 chapters, flowing on from here / Re-read this chapter / Back to contents |
| ec (imported, last chapter) | 全书读完啦 / 整本书已读完 · 从这里继续 | Book finished / The whole book is finished · continue from here |
| mm.play / tts / sound / hide / exit | 播放 / 暂停 / 朗读 / 环境音 / 隐藏小球 / 退出极简模式 | Play / Pause / Read aloud / Ambience / Hide ball / Exit minimal mode |
| mm.pos | 第 N / M 段 (+ · 朗读同步中 / · 朗读已开) | Para N / M (+ · reading along / · read-aloud on) |
| dock.speed | 流动速度 | Flow speed |
| chip.tts / min / nodes | 朗读 / 极简 / 节点 | Read aloud / Minimal / Nodes |
| chip.sound (+count) | 环境音 / 环境音 · N | Ambience / Ambience · N |
| chip.voice | 语音 · 内置 / 语音 · 系统 | Voice · Built-in / Voice · System |
| chip.font | Aa · 衬线 / Aa · 无衬线 / Aa · 手写 / Aa · 圆体 | Aa · Serif / Aa · Sans / Aa · Hand / Aa · Rounded |
| chip.sleep (active) | 定时 · 还剩 N 分钟 | Timer · N min left |
| pn.sound.h / vol / hint | 环境音库 · 自由混播 / 音量 / 12 段全部来自 SpritePilot 环境音集的真实录音（CC0 1.0 公共领域——可商用，无需署名）。点按播放，可多轨叠加；首次播放后浏览器会缓存录音。 | Ambience library · mix freely / Volume / All 12 are real recordings from the SpritePilot ambience set (CC0 1.0 public domain — free for commercial use, no attribution needed). Tap to play; layer several at once. Recordings are cached by the browser after first play. (Adapt "browser" → "app" on Android.) |
| pn.voice.h | 朗读语音 | Narration voices |
| pn.eng.builtin / system | 内置引擎 / 系统语音 | Built-in / System voice |
| pn.zh.b / s | 中文 · Piper / zh_CN-huayan 女声 · MIT 许可 · 约 63 MB | Chinese · Piper / zh_CN-huayan female voice · MIT licence · ~63 MB |
| pn.en.b / s | 英文 · Kokoro-82M / 量化 ONNX · Apache 2.0 · 约 92 MB · 点下载会在本页加载引擎，加载后试听与英文朗读都在本页神经合成 | English · Kokoro-82M / Quantised ONNX · Apache 2.0 · ~92 MB · Download loads the engine on this page; once loaded, trials and English narration are synthesised neurally in-page (adapt "this page" → "in the app") |
| btn.try / download states | 试听 / 下载 / 下载中… / 已下载 / 加载中… / 就绪 / 重试 | Try / Download / Downloading… / Downloaded / Loading… / Ready / Retry |
| pn.kokoro.sel + voices | 英文语音（Kokoro）/ Heart · 女声（美音）/ Bella · 女声（美音）/ Michael · 男声（美音）/ Emma · 女声（英音） | English voice (Kokoro) / Heart · Female (US) / Bella · Female (US) / Michael · Male (US) / Emma · Female (UK) |
| pn.check.b / s / btn | 声音自检 / 播放一小段铃声——先确认扬声器和媒体音量没问题 / 播放铃声 | Sound self-check / Plays a short chime — first confirm your speaker and media volume are fine / Play chime |
| pn.lang.auto / zh / en | 自动识别 / 中文 / 英文 | Auto-detect / Chinese / English |
| pn.try.sys | 试听当前系统语音 | Try current system voice |
| pn.voice.hint | 语音来自官方开源仓库：Kokoro-82M（hexgrad，Apache 2.0）· Piper zh_CN-huayan（MIT）。点英文「下载」会在本页加载 Kokoro 引擎（kokoro-js + ONNX WASM），之后试听与英文段落都在本页合成播放，加载完成会自动播放一段示例。中文 Piper 模型会缓存给 App 使用；本预览里中文朗读用系统语音，点按即同步发声。引擎失败时诊断行会写明原因并回退系统语音，绝不无声。语速跟随上方流动速度。 | (Full English in preview I18N — copy verbatim; adapt "this page"/"kokoro-js + ONNX WASM" to the Android mechanism in phase 2, or keep the sentence and mark it phase-2.) |
| pn.lang.h / font.h | 界面语言 · Language / 字体与字号 | Interface language · 语言 / Font & size |
| font.serif / sans / hand / round | 衬线 / 无衬线 / 手写 / 圆体 | Serif / Sans / Hand / Rounded |
| pn.night.h / day / on | 夜间护眼模式 / 白天 / 夜间 · 暖纸 | Night eye-care mode / Day / Night · Warm paper |
| night.auto | 22:00–07:00 自动切换：关 / 开 | Auto-switch 22:00–07:00: Off / On |
| pn.night.hint | 夜间模式使用暖纸色背景、暖灰文字，亮度更柔和。开启自动切换后，22:00–07:00 自动进入夜间模式；手动切换优先。 | Night mode uses a warm paper background with warm dark-grey text and softer brightness. With auto-switch on, night mode runs 22:00–07:00; the manual toggle takes priority. |
| pn.sleep.h | 睡眠定时 · 到时自动停 | Sleep timer · stops automatically |
| sl.15/30/45/60/ch/off | 15 分钟 / 30 分钟 / 45 分钟 / 60 分钟 / 本章结束 / 关 | 15 min / 30 min / 45 min / 60 min / Stop at chapter end / Off |
| pn.sleep.hint | 锁屏控制走系统媒体会话：锁屏界面和耳机线控的播放 / 暂停、上一段 / 下一段都与 App 同步。 | Lock-screen controls use the system media session: play / pause and previous / next work from the lock screen and headphone remotes, in sync with the app. |
| pn.nodes.h / exp / imp / hint | 复习节点 · 修改即时保存 / 导出 JSON / 导入 JSON / 改名与删除（软删除，可恢复）都会保存。把导出的 JSON 在另一台设备导入即可恢复节点——换设备不丢失。真正的云同步将在后续版本推出。 | Review nodes · edits save instantly / Export JSON / Import JSON / Renames and deletions (soft-delete, restorable) are saved. Import the exported JSON on another device to restore your nodes there — nothing is lost when you switch devices. True cloud sync arrives in a later version. |
| pn.bm.h / ph / add | 书签 · 标下来，随时跳回 / 给这段加个备注（可选）/ 添加书签 | Bookmarks · mark it, jump back anytime / Add a note for this paragraph (optional) / Add bookmark |
| pn.hist.h | 阅读历史 · 点一下回到上次位置 | Reading history · tap to pick up where you left off |
| Toasts (selection — all toasts from the code) | 正在读：{title} / 本章读完 · 3 秒后自动进入下一章 / 已取消自动连播 / 自动连播已开 · 每章结束后 3 秒进入下一章 / 自动连播已关 / 书签已添加 · {short} 第 N 段 / 书签已删除 / 已跳到书签 / 回到上次读到的位置 / 从本章开头重读 / 第一章不在预览中——为你打开第二章 / 第四章不在预览中——为你打开第三章 / 朗读已开 · 中英文语音自动切换 / 朗读已关 / 正在混播 N 段环境音 / 环境音已全部关闭 / 睡眠定时：N 分钟后停止 / 睡眠定时：本章结束时停止 / 睡眠定时到时 · 全部已停止，明天见 / 本章读完 · 睡眠定时已停止一切，明天见 / 夜间护眼已开 · 暖纸色背景 / 已切回白天模式 / 自动切换已开：22:00–07:00 进入夜间模式 / 自动切换已关 / 极简模式 · 一行文字——点文字可播放/暂停 / 小球已隐藏 · 点右侧边缘小条唤回 / 节点已改名并保存 / 节点已删除——可在节点面板恢复 / 节点已恢复 / 节点已导出为 JSON——在另一台设备导入即可恢复 / 已导入 N 个节点——改名与删除已同步 / 该文件中没有匹配的节点 / 导入失败：不是有效的节点 JSON 文件 / 已导入《{title}》· 共 N 章 M 段 · 生成 K 个图表复习节点 / 该文件里没有文本 / 只支持 TXT / MD / DOCX 文件 / DOCX 解析组件未加载，请刷新后重试 / 导入失败：DOCX 文件无法解析（可能已损坏）/ 此浏览器不支持朗读 / 此浏览器不支持环境音播放 / 语音下载失败——已回退系统语音 / {中文/英文}内置语音已下载并缓存 / 界面语言：中文 (sic — the preview shows "界面语言：中文" even when switching to English; see A8) / 横屏 / 竖屏 / 已跳到节点：{name} | (English equivalents are all in the preview's T() calls — copy them verbatim from the source; do not re-translate.) |

**Implementation rule:** keep the string table as data (`I18n.kt`: `Map<String, Pair<String,String>>` or two `strings.xml`-like maps) keyed exactly as above, so the zh/en toggle re-renders without recreating the Activity. Do not use Android's locale-based `resources` switching for this toggle — the preview switches in place.

---

## 8. DOCX import design + parser choice

### 8.1 Flow (from the preview)

1. Entry points: Home card 导入文档, bottom-tab 导入. Opens the system file picker (Android: `ActivityResultContracts.OpenDocument`, MIME `text/plain`, `text/markdown`, `application/vnd.openxmlformats-officedocument.wordprocessingml.document`; accept `.txt`, `.md`, `.docx`). The preview's `<input accept=".txt,.md,.docx">` maps directly to this.
2. TXT/MD: read as UTF-8 text. DOCX: extract raw text (see §8.2), then the same pipeline.
3. **Chapter split** (`parseChapters`, preview logic — reproduce exactly): split into lines, trim, drop empties, drop any line containing "书页" (page-footer noise from the source docx). A line is a chapter heading iff it matches `^(Chapter\s+\d+|Part\s+\d+|Section\s+\d+|#{1,3}\s|第[一二三四五六七八九十百千零\d]+章|导论|绪论)` **and** is ≤ 40 characters; heading text has leading `#{1,3} ` stripped. Otherwise the line is a paragraph appended to the current chapter. If no heading is ever found, the whole file is one chapter titled with the file's base name (extension stripped).
4. **Table/node detection** (`isTableLine`): a line is a table line iff it contains `|` **or** matches `/^(Figure|Table|Chart)\s*\d/i`. Consecutive table lines form one group → one chart block / review node ("Chart node N · {chapter title}"). A chapter's `nodes` count = number of such groups. (For DOCX, tables come from the document structure, not from `|` lines — see §8.2.)
5. Totals: `totalParas` = all paragraph lines; `totalChars` = sum of paragraph lengths. Hero shows "约 X 万字" when ≥ 10,000 chars (1 decimal), else "约 Y 千字".
6. `loadBook()`: pause playback, stop countdown, **clear history + bookmarks**, reset node state, replace the chapter list, rebuild all chapter containers, rebuild the Home chapter list and hero (title = file base name, meta "尚未开始 · 0 / {totalParas} 段", bar 2%), persist the parsed book (preview: `localStorage` key `flowreader-imported-book`; native: Room — see §8.4), open Chapter 0 in the Reader, toast "已导入《{title}》· 共 {N} 章 {M} 段 · 生成 {K} 个图表复习节点".
7. **Restore on launch:** if a saved imported book exists, load it (silently, no toast) instead of the sample book. If the saved JSON is corrupt/invalid, fall back to the sample book silently.
8. Failure toasts (exact wording in §7): no text in file; unsupported type; DOCX parser not loaded; DOCX unparseable (may be damaged).
9. The preview's chapter-heading regex and table detection are heuristics tuned to the 考研政治 docx. Keep them verbatim for TXT/MD; for DOCX use the document's real structure where it exists (below) and fall back to the same heuristics on the extracted text.

### 8.2 Parser choice — DECISION

**mammoth.js cannot be used in Kotlin.** The preview loads `assets/mammoth.browser.min.js` (642 KB) and calls `mammoth.extractRawText({arrayBuffer})`. There is no JVM/Kotlin mammoth. The choice is between:

| Option | Size cost | Table support | Android fit | Verdict |
|---|---|---|---|---|
| **A. In-house parser: `java.util.zip` + `XmlPullParser` over `word/document.xml`** | ~0 (stdlib only) | Native — `w:tbl` elements map 1:1 to chart blocks; `w:tr`/`w:tc` → rows/cells; heading styles (`w:pStyle` = Heading 1/2, or the text regex) → chapters | Excellent — no dependencies, no native libs, instant startup, full control over the `\|`-line fallback | **CHOSEN (primary)** |
| B. Apache POI (`poi-ooxml`, `XWPFDocument`) | +6–10 MB APK (poi-ooxml + xmlbeans + commons), needs core-library desugaring, slow first load | Excellent (`XWPFTable`) | Works but heavy; known Android pain (method count, `javax.xml` gaps, memory on large docs) | Fallback only |
| C. docx4j | +10 MB, JAXB-based | Good | Poor on Android (JAXB removed from Android; needs repackaged JAXB, fragile) | Rejected |
| D. WebView + mammoth.js | Ships a JS engine + 642 KB lib | Same as preview | Absurd for a native rebuild; breaks offline-first, slow, unmaintainable | Rejected |

**Chosen: A — in-house DOCX parser (`DocxParser.kt`).** Justification:
- **The preview only needs what mammoth's `extractRawText` gives**: plain paragraphs in order + table structure. A `.docx` is a ZIP; `word/document.xml` is flat XML: `w:p` → paragraph (concatenate `w:t` runs, honouring `w:tab`/`w:br` as spaces/line breaks), `w:tbl` → table (rows `w:tr`, cells `w:tc`, first row = header), heading detection via `w:pStyle` (`Heading1`/`Heading2`/Title) **or** the preview's text regex as fallback. `XmlPullParser` is built into Android and streams (no whole-document DOM in memory — the source book is ~200–700 MB PDFs in the user's history, but the DOCX is ~67k chars; still, streaming is the safe default).
- **Size:** zero dependency weight — matters because the app already carries ~3.7 MB of ambience audio and optionally ~155 MB of voice models on demand; POI's 6–10 MB would be the largest single code dependency for a job the stdlib does in ~200 lines.
- **Reliability:** fewer moving parts than POI on Android (no desugaring, no `xmlbeans` classloading failures, no 64k-method pressure). Edge cases to handle explicitly: `w:instrText` (fields — skip), `w:hyperlink` runs (include text), `w:footnoteReference` (skip), nested tables (flatten inner table text into the cell, do not create nested nodes), `word/document.xml` missing → "DOCX 文件无法解析" toast.
- **Table support for review nodes:** this is the deciding functional point. The preview's `extractRawText` flattens tables into `|`-separated lines and re-detects them heuristically. The in-house parser sees real `w:tbl` elements, so chart blocks get true headers/rows/cells instead of re-parsed pipe text — strictly better fidelity than the preview, with identical visible output.
- **Fallback:** if the in-house parser throws on a malformed file, show the preview's "导入失败：DOCX 文件无法解析（可能已损坏）" toast. Apache POI is documented as the fallback **only if** real-world DOCX files prove the in-house parser insufficient (e.g. heavily styled docs where heading detection by style fails and the text regex also misses) — do not add POI pre-emptively; revisit after user testing with their actual files.

Also handle: `.docx` files that are actually `.doc` (OLE2, not ZIP) → unsupported-type toast; password-protected DOCX → unparseable toast; very large files → parse on a background dispatcher with a progress indicator (the preview blocks the UI thread; native must not).

### 8.3 Node JSON export / import

- Export: `flowreader-nodes.json`, shape `{app:"FlowReader", kind:"review-nodes", version:1, exportedAt:<ISO-8601>, nodes:[{id, original, name, deleted}]}`. Android: `CreateDocument("application/json")` SAF contract, default name `flowreader-nodes.json`.
- Import: `OpenDocument("application/json")`; parse; match entries to current-book nodes by `original` name **or** `id`; apply `name` + `deleted`; toast "已导入 N 个节点——改名与删除已同步" or "该文件中没有匹配的节点"; invalid file → "导入失败：不是有效的节点 JSON 文件". **Cloud sync is explicitly out of scope** (preview: "真正的云同步将在后续版本推出") — JSON file transfer is the whole sync story for v1.

### 8.4 Persistence (Room vs DataStore)

- **Room** (`AppDatabase`, entities: `BookEntity`, `ChapterEntity`, `ContentBlockEntity` — or blocks as a JSON column on the chapter for v1, `ReviewNodeEntity`, `BookmarkEntity`, `HistoryEntity`, `ProgressEntity`): everything that is content or user data. DAOs per entity. The sample book ships as `assets/sample-book.json` and is seeded into Room on first launch (or read directly from assets each launch — either is fine; seeding into Room keeps one code path for sample vs imported books, so prefer seeding).
- **DataStore (Preferences)**: `ui_language` (zh default), `font_family`, `font_size_sp` (18), `flow_speed` (1.0), `tts_engine` (builtin), `tts_lang_mode` (auto), `tts_voice_uri`, `kokoro_voice_id` (af_heart), `night_manual` (null), `night_auto` (false), `auto_next` (false), `ambience_volume` (0.8), `ambience_active_ids` (set), `sleep_mode` (off), `sleep_end_epoch` (0), `last_book_id`, `minimal_ball_pos` (x/y or edge), `ball_hidden` (false).
- Imported books persist across launches (preview's `localStorage` restore behaviour, upgraded to Room). The sample book is never overwritten by an import — an import *replaces the active book*; keep the sample book row intact so "restore sample" is possible (the preview cannot do this; it is a safe, invisible improvement — flag it in the report, do not surface it as UI unless the parent asks).

---

## 9. Build / test path

- **Build:** Gradle (Kotlin DSL), AGP + Kotlin 2.x, Compose BOM. `minSdk 26, targetSdk 34, compileSdk 34`. Dependencies (v1): Compose BOM (ui, material3, navigation-compose, activity-compose, lifecycle-viewmodel-compose/runtime), Room (`room-runtime`, `room-ktx`, KSP), DataStore Preferences, MediaSessionCompat (`androidx.media:media`), `androidx.core:core-ktx`, coroutines. **No** POI, docx4j, WebView JS bridge, or network voice libs in v1. Phase 2 adds `onnxruntime-android` + WorkManager/DownloadManager.
- **Suggested verification checklist (mirror the preview's behaviours):**
  1. Splash: creak at ~170 ms, meow at ~950 ms, tap skips, replay button replays with sound.
  2. Home: hero progress updates after reading; chapter rows 01/04 redirect with the right toast; 02/03 open sample content.
  3. Reader: tap paragraph → starts there; tap a single word → starts at that word; focus highlight is exactly one word / 1–2 Chinese chars at a time; speed slider changes pacing live; seen/current/unread opacities correct.
  4. TTS: EN paragraph switches to an English voice, ZH to Chinese; trial buttons speak; self-check chime sounds; diagnostics line never empty.
  5. End card: countdown 3→2→1 with cancel; auto-next toggle persists; last-chapter card shows the re-read/home variant.
  6. Minimal: line scrolls with focus at 38% width; ball drags, snaps to edge, fades near focus word; hide/recall tab works; menu items work.
  7. Sleep: 15-min timer fires (test with a debug short timer), chapter-end mode stops at the end card; ambience fades 1.5 s.
  8. Night: manual toggle, auto 22:00–07:00 (test by mocking clock), warm paper `#F5EFE0` everywhere including minimal stage.
  9. Nodes/bookmarks/history: rename/delete/restore persist across process death; JSON export/import round-trips to another install.
  10. Import: the user's real 考研政治 DOCX → 47 chapters, tables become chart nodes, hero updates, restore-on-relaunch works. Also TXT/MD import and a corrupt DOCX (expect the unparseable toast).
  11. MediaSession: lock-screen play/pause + prev/next paragraph from a real device; headphone remote.
  12. Landscape: toggle button + real rotation; no clipped controls; minimal line stays one row.
  13. i18n: toggle to English — every chrome string changes, reading content does not; toggle back.
- **Known preview caveats carried over (do not "fix" silently):** in the web preview, spoken output came from the device system speech, not Kokoro/Piper, and real-device voice playback was still unverified — the native v1 uses system TTS by design, so this is resolved by architecture, but **real-device read-aloud in Chinese and English must still be tested by the user**. Lock-screen MediaSession was never verifiable in headless audit — test on a real device.

---

## 10. Ambiguities & gaps — decisions the implementing agent must make

These are behaviours the preview does not determine, or where the preview contradicts itself. **Do not guess silently — pick the option marked RECOMMENDED and note the choice in the implementation report.**

- **A1 — "我的" (Profile) tab.** The preview wires no handler to it. RECOMMENDED: keep it as a no-op in v1 (tapping does nothing, matching the preview) and surface it as an open question to the parent — do not invent a Profile screen.
- **A2 — Home date.** Preview hard-codes "12月5日 · 星期六". RECOMMENDED: compute the real current date in the user's locale (e.g. "12月7日 · 星期一" / "Monday, Dec 7"). Verify the weekday with the device calendar; never hard-code.
- **A3 — Paragraph counter vs chart blocks.** The preview's counter ("第 N / 15 段") counts only `<p class="para">` (15 in ch. 2), but the chart block sits in the flow between paragraphs 2 and 3 and the node rail counts it as a position. RECOMMENDED: counter counts paragraphs only (15/7), matching the preview; the chart block is not a numbered paragraph but is reachable via node-rail jumps and counts as a focus position for scrolling only. `sample-book.json` records both `flowIndex` (incl. chart) and paragraph-only numbering — keep both fields.
- **A4 — Full-book chapter list (chapters 5–47).** The preview names only chapters 1–4; the "47 chapters / 5 parts" totals are claims in text, with no titles, part boundaries, or paragraph counts for chapters 5–47. RECOMMENDED: do not invent them. Before any import, Home shows exactly the 4 preview rows. After import, the list comes from the imported document. If the user wants the full 47-chapter list without importing, that needs the real book's table of contents — ask the parent.
- **A5 — Sample-book paragraph totals.** Home says ch. 2 has 58 paragraphs and ch. 3 has 51, but the sample ships 15 and 7. The preview's hero says "2,015 段 · 约 6.7 万字" for the whole book. RECOMMENDED: treat 58/51/2,015 as the *full book's* counts (display only), and 15/7 as the *sample's* actual content. The progress bar and "第 N / M 段" counter use the sample's actual counts (15/7) while the sample is active.
- **A6 — 手写 (Hand) and 圆体 (Rounded) fonts on Android.** The preview's font stacks reference desktop fonts (Segoe Print, Bradley Hand, Comic Sans MS; ui-rounded/SF Pro Rounded) that do not exist on Android. RECOMMENDED: Serif → `FontFamily.Serif`; Sans → default; Hand → bundle a handwriting font (e.g. a SIL-OFL handwriting font) **or** fall back to `FontFamily.Cursive` and note it; Rounded → use the system rounded font if the device offers one, else default sans. Do not download fonts at runtime in v1.
- **A7 — Sleep timer across process death.** The preview's timer lives in page memory. RECOMMENDED: persist mode + end time in DataStore; on restart, if a timed sleep's end time has passed, treat as fired (mode off); if still in the future, resume the countdown. Document whichever is implemented.
- **A8 — Language-toggle toast bug.** The preview's `setLang` toast is `T('界面语言：中文','Interface language: English')` — i.e. it shows "界面语言：中文" when switching *to* English and "Interface language: English" when switching *to* Chinese (backwards). RECOMMENDED: fix it on Android (toast names the language just selected) and note the fix; do not reproduce the bug.
- **A9 — "语音 · 内置" chip vs v1 engine.** The preview defaults to the built-in engine, whose downloads are real but whose narration falls back to system speech. On Android v1 there is no built-in engine yet. RECOMMENDED: keep the chip and the panel rows exactly as specified, implement the **download + cache** in v1 (§4.3), keep narration on system TTS, and label the status line honestly ("当前发声：系统语音…"). Do not show a fake "Kokoro ready" state.
- **A10 — Creak file size mismatch.** `SOURCES.md` says the trimmed `window-creak.mp3` is 8,757 bytes; the shipped preview asset is 9,693 bytes. RECOMMENDED: use the shipped file and trim at playback (0.17–0.97 s) as specified in §5.2.
- **A11 — Ambience seam.** The preview hides MP3 loop seams with dual-source crossfading; plain `MediaPlayer.setLooping` will have a faint seam. RECOMMENDED: accept the seam in v1 (note it), consider ExoPlayer crossfade in phase 2.
- **A12 — Minimal-mode ball position persistence.** The preview keeps the ball position in page memory only. RECOMMENDED: persist last edge/position + hidden state in DataStore; restore on entering minimal mode.
- **A13 — Desktop side panel.** The preview's ≥980 px side panel (feature bullets, "示例书：…" line) is web-preview chrome. RECOMMENDED: do not implement on Android (a phone/tablet app has no equivalent surface). Its strings are not in the §7 table for that reason.
- **A14 — `cafe.mp3` / `storm.mp3`.** Present in `static/sounds/` but absent from the preview's 12-tile ambience grid. RECOMMENDED: exclude from v1 (see §5.1). If the parent wants them, they are two extra tiles — a trivial addition, not a redesign.
- **A15 — Import while a book is already imported.** The preview replaces the active book outright (history/bookmarks cleared). RECOMMENDED: same behaviour on Android, but keep the previous book's Room rows (do not delete) so the user can switch back later if a book-switcher is ever added; the active book is a single `last_book_id` setting.

---

## Appendix — Reference inventory (for audit)

- Reference file: `~/workspace/flow-reader-clean-push/preview-app/index.html` — 173,004 bytes, 2,316 lines, title "FlowReader 4.3 预览", one inline `<script>` (IIFE), `mammoth.browser.min.js` (642,194 bytes) loaded from `assets/`.
- Preview assets: `assets/mammoth.browser.min.js`; `assets/splash-cat.png` (91,376 bytes) + `assets/splash-cat.webp` (7,400 bytes); `assets/sounds/` — 12 SpritePilot ambience MP3s (317,996 bytes each) + `kitten-meow.mp3` (5,448) + `window-creak.mp3` (9,693).
- Sound provenance: `~/workspace/flow-reader-clean-push/static/sounds/SOURCES.md` (SpritePilot CC0 set + cafe/storm + the 8 v5.0 SFX + meow/creak — the v5.0 SFX are **documented there but blocked for this rebuild**; only meow/creak/ambience are in scope).
- Comparison glance: `~/workspace/ts-spaces/flowreader-yu-lan/index.html` (162,624 bytes, also "FlowReader 4.3", same chapter-2/3 sample headings, 22 `.para` elements) — consistent with the clean-push preview; no conflicting spec found. The clean-push preview is authoritative where they differ.
- Sample book data: `docs/sample-book.json` (this directory) — chapters 2–3 verbatim, chapters 1/4 metadata only, chapters 5–47 explicitly unknown.
