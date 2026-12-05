# FlowReader 氛围音录音来源（v4）

本目录的 12 首真实录音全部来自 **SpritePilot 环境音组**，其余声音为程序化合成（见下表）。

## 真实录音（CC0 1.0，公共领域）

- **来源页面**：https://spritepilot.com/free-game-assets/sound-effects/ambient
- **下载包**：https://spritepilot.com/free-assets/sound-effects/ambient/spritepilot-sound-effects-ambient.zip?v=b75wv
  （整组 zip，18.8 MB，2026-12-05 下载并核验：12 首 MP3 各 317,996 字节、ffprobe 均可解码、时长均为 13.2 秒、无缝循环）
- **作者**：SpritePilot
- **许可**：CC0 1.0 Universal（公共领域，可商用、可再分发、无需署名）。许可全文见随包 `LICENSE.txt`，在线版：https://creativecommons.org/publicdomain/zero/1.0/

| 文件 | 声音 | 原名 / 描述 |
|---|---|---|
| rain.mp3 | 雨声 | Rain — Steady rain on leaves and ground |
| wind.mp3 | 风声 | Wind — Strong wind through trees |
| campfire.mp3 | 篝火 | Campfire — Crackling and popping fire |
| forest.mp3 | 森林 | Forest — A peaceful forest with birds |
| cave.mp3 | 洞穴 | Cave — Water dripping in a quiet, echoing cave |
| ocean.mp3 | 海浪 | Ocean — Waves washing onto a sandy beach |
| river.mp3 | 溪流 | River — A stream flowing over rocks |
| night.mp3 | 夏夜 | Night — Crickets on a calm night |
| desert-wind.mp3 | 沙漠风 | Desert wind — Dry wind blowing over sand |
| city-night.mp3 | 城市夜 | City at night — Distant traffic and a quiet city hum |
| dungeon.mp3 | 地牢 | Dungeon — Dripping water and a low draft underground |
| rain-roof.mp3 | 屋檐雨 | Rain on a roof — Rain pattering on a wooden roof |

> 注：SpritePilot 页面提示 MP3 有少量编码填充（接缝处可能有极轻微停顿），本应用用双声源交叉淡化循环消除接缝；WAV/OGG 原文件在下载包中，未随仓库分发。

## 程序化合成（无录音文件、无版权问题）

以下声音仍由 Web Audio API 实时合成，界面如实标注“合成”：

| 声音 | 原因 |
|---|---|
| 白噪音 / 粉红噪音 / 棕噪音 | 噪声本身无版权问题，合成即足够 |
| 咖啡馆 | SpritePilot 无现成单首，暂保留合成（雨声+人声嘈杂的程序化近似），不虚构来源 |
| 雷雨 | SpritePilot 无现成单首，暂保留合成（雨声低通 + 随机低频轰鸣），不虚构来源 |

## 备选来源（未采用，仅记录）

- archive.org CC0 合集（直链 `https://archive.org/download/<id>/<文件名>`，如 rain-sounds-gentle-rain-thunderstorms、ocean-sea-sounds、CricketsAndFrogs、FireFavorite）
- Pixabay 音效（Pixabay Content License，可商用、无需署名，如 Soft Rain 111154、Ocean Waves 112906/111362、Birds Forest Morning 15924、Campfire 119594）
