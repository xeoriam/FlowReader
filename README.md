# FlowReader（浮现阅读）

[![Build FlowReader](https://github.com/xeoriam/FlowReader/actions/workflows/build.yml/badge.svg)](https://github.com/xeoriam/FlowReader/actions/workflows/build.yml)

一款用 Rust + Tauri 2 写的**极简免手翻阅读器**：文字像水流一样逐行浮现、自动滚动，眼睛只跟着焦点行走；能听、能调速、能换字体，横竖屏自动适配，读完还能记下节点、书签和阅读位置。

当前版本：**v5.0**（移动端优先，桌面端 UI 尚未设计）。

## 解决什么问题

| 痛点 | 常见做法 | FlowReader 的做法 |
|---|---|---|
| 长文/背诵资料要一直手动翻页、划屏 | 手指不停滑，眼睛找行找半天 | 自动滚动 + 焦点行高亮，手完全不用动 |
| 读着读着就走神、串行 | 靠意志力 | 逐行浮现 + 朗读同步，视线被“带着走” |
| 手机/平板横竖换着拿，排版总别扭 | 手动转屏、手动调字号 | 监听方向/窗口比例，横竖屏自动切换版式 |
| 想听又想看、想静心又怕吵 | 另开一个音乐 App | 内置朗读 + 氛围音混音，一个 App 搞定 |

目标用户：备考人群（大段背诵资料）、长文阅读者（论文/报告/小说）、需要大字慢速与焦点辅助的视疲劳人群。

## 功能（截至 v5.0）

**流动阅读**

- 逐行浮现 + 自动滚动：焦点行固定在屏幕约 1/3 处，上一行淡出但保留 2 行上下文，全程免手翻。
- 速度 0.5×–3× 连续可调（步进 0.1×），节拍与渲染解耦，改倍速不动渲染。
- 简约模式：整章文字变成一条单行传送带，焦点逐字高亮，按单词边界切分，绝不从单词中间截断。
- 自动分章（按「第 X 部分 / 第 X 章」识别），章节侧边栏可跳转。

**朗读与声音**

- 朗读真出声：英文 Kokoro-82M（Apache 2.0，约 90MB）、中文 Piper 华妍（MIT，约 60MB），首次下载后缓存离线可用；无对应语音时回退系统 `speechSynthesis` 并明确提示。
- 焦点单步推进器：一次只走一个中文字/英文单词，音频领先时连续单步追帧，3.0× 不跳变。
- 中文焦点按常用二字词最大匹配切分，保证每个焦点单元 ≤ 2 个汉字。
- 14 首 CC0 真实录音氛围音（雨、风、海浪、篝火、森林、溪流、洞穴、夏夜、沙漠风、城市夜等），双声源交叉淡化无缝循环，独立音量可与朗读混音。来源与许可见 `static/sounds/SOURCES.md`。
- v5 UI 音效：点按、切章、书签、定时结束、读完一章、跳转、出错、逐行 tick（默认关）共 8 个 CC0 真实录音；朗读时自动闪避压低，音效总开关/音量/分项独立设置。
- 睡眠定时 15/30/45/60 分钟或「读完本章停」，到点朗读与流动停、氛围音 1.5 秒淡出；MediaSession 锁屏控制（播放/暂停/上一段/下一段）。

**动效（v5）**

- 统一动效语言：微反馈 150ms / 常规 250ms / 场景 350ms，只用 `transform` 与 `opacity`。
- 焦点在字/词之间 40ms 平滑滑行（仍是严格单步，不跳段）；章节切换旧章下沉、新章浮现；顶部 2px 阅读进度线平滑流动。
- 按压缩放、底部栏弹簧滑入滑出、悬浮球弹性吸附、书签小圆点飞向进度入口、首页卡片首次依次入场、夜间模式 300ms 交叉过渡、加载骨架屏。
- 关键操作轻震（书签 / 切章 / 定时），可在设置里关闭。
- 全部遵循系统「减弱动态效果」（`prefers-reduced-motion`）。

**阅读辅助**

- 回顾节点：自动提取章节内的要点节点，可跳转、改名、软删除、恢复，支持 JSON 导出/导入换设备。
- 书签：当前段落存一条，可写一句备注，抽屉里点按跳转、左滑删除。
- 阅读记录：最近章节、章内第 X/Y 段、上次阅读时间，点一条回到当时位置。
- 点击/自动下一章：章末出现「下一章」卡片 + 3 秒倒计时自动进入（可取消，设置里可关）。
- 夜间护眼模式：暖色纸感背景，可按 22:00–07:00 自动切换，手动优先，全局无白色残留。
- 悬浮球可拖动、松手吸附边缘、靠近焦点词自动变淡让位，可在设置里隐藏。
- 进度、倍速、字体、节点、书签、阅读记录全部本地保存，崩溃/重开后回到上次那一行。

## 技术栈

| 层 | 技术 |
|---|---|
| 应用壳 | Tauri 2（`src-tauri/`） |
| 前端 | SvelteKit 5 + TypeScript + Vite（`src/`） |
| 阅读核心 | Rust crate `crates/flow-core`：段落流模型、节拍器、TXT/MD/DOCX 导入、自动分章 |
| 朗读 | kokoro-js（英文）+ piper-plus（中文），Web Audio |
| 氛围音 | Web Audio + Cache Storage 缓存的 CC0 MP3 |
| CI | GitHub Actions：自动打 Android debug APK |

## 目录结构

```
flowreader/
├── crates/flow-core/        # Rust 阅读核心：段落流、节拍器、导入、分章（含单元测试）
├── src/                     # SvelteKit 前端
│   ├── lib/                 # reader / tts / ambience / sfx / motion / night / progressStore / store 等
│   └── routes/              # +page.svelte（书架）、reader/+page.svelte（阅读页）
├── src-tauri/               # Tauri 配置、Rust commands、Android 工程、图标
├── scripts/                 # 切分器/推进器 Node 测试、构建后清理、Android 环境脚本
├── static/                  # 氛围音与 UI 音效 mp3
├── .github/workflows/       # build.yml：Android APK 打包
└── *.md                     # 产品定位、各版本修改方案、M0 准备记录
```

## 本地开发

需要 Node.js 20+、Rust stable，以及对应平台的 Tauri 依赖（Windows 需 WebView2；Linux 需 `libwebkit2gtk-4.1-dev` 等）。

```bash
npm install          # 安装前端依赖
npm run dev          # 只跑前端（浏览器预览，无 Tauri 后端）
npm run tauri dev    # 跑完整桌面应用
```

移动端（Android）：

```bash
npm run tauri android init     # 首次初始化（工程已生成在 src-tauri/gen/android）
npm run tauri android dev      # 连真机调试
```

## 构建与打包

```bash
npm run build                  # 前端构建到 build/（postbuild 自动删掉用不到的 ORT wasm）
npm run tauri build            # 产出桌面安装包
npm run tauri android build -- --debug --apk --split-per-abi   # 按 CPU 架构分包（不产通用包）
```

`npm run build` 的 `postbuild` 会删掉 onnxruntime-web 构建时顺带产出的 wasm（约 49MB）——运行时统一从 jsDelivr 加载，本地副本用不到。Android 打包用 `--split-per-abi`：按 arm64 / arm / x86 / x86_64 分别出 APK，不再打通用包（v5 包体瘦身）。推送 `main` 后 `.github/workflows/build.yml` 会在 GitHub Actions 上自动打包，产物在该次运行页面的 Artifacts 里下载；桌面端安装包需本地执行 `npm run tauri build`。

## 测试

```bash
cargo test --manifest-path crates/flow-core/Cargo.toml   # flow-core 单元测试
npx tsx scripts/focus-stepper.test.ts                    # 焦点切分/推进器 Node 测试
npm run check                                            # svelte-check 类型检查
```

## 文档

| 文件 | 内容 |
|---|---|
| [产品定位与架构方案.md](产品定位与架构方案.md) | 产品定位、功能优先级、技术选型、分层架构、里程碑 |
| [第二版修改方案.md](第二版修改方案.md) | v2：按钮尺寸、氛围音库、横屏适配、简约模式、分章与节点 |
| [第三版修改方案.md](第三版修改方案.md) | v3：内置音源、专注模式内化、单行传送带、图标重绘 |
| [第四版修改方案.md](第四版修改方案.md) | v4：真实录音氛围音、朗读出声、FocusStepper、Slider 组件 |
| [第4.1版修改方案.md](第4.1版修改方案.md) | v4.1：去掉合成音、中文焦点 1–2 字 |
| [第4.2版修改方案.md](第4.2版修改方案.md) | v4.2：简约模式朗读跟读、节点持久化、睡眠定时、夜间模式 |
| [第4.3版修改方案.md](第4.3版修改方案.md) | v4.3：节点入口外显、阅读记录、书签、自动下一章、字距修复、悬浮球拖动 |
| [第五版修改方案.md](第五版修改方案.md) | v5：UI 音效、动效语言、包体瘦身（交接文档） |
| [朗读音源调研.md](朗读音源调研.md) | TTS 音源选型调研 |
| [M0-准备记录.md](M0-准备记录.md) | 环境搭建与各版本实测记录 |

## 已知限制

- 桌面端 UI 尚未设计，当前以移动端体验为准。
- 英文语音模型（约 90MB）、中文语音模型（约 60MB）与推理 wasm 需首次联网下载后缓存。
- 部分功能（朗读出声、锁屏控制、扫码安装 APK）尚未在真机上完整验收，以 GitHub Actions 产出的安装包为准。

## 许可证

MIT，见 `package.json`。

## 作者

FlowReader 由 **xeoriam** 与 **Muse**（Meta 的个人 AI 助手）共同开发。Muse 负责产品方案、架构与 v1–v4.3 的实现，xeoriam 负责需求、评审与 CI 打包。
