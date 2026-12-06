# FlowReader 声音资源来源（v4.1 氛围音 + v5 UI 音效）

本目录的 14 首录音全部为真实录音，无合成音（v4.1 起白/粉/棕噪音、合成版咖啡馆/雷雨已全部下架）。

## 真实录音

### SpritePilot 环境音组（CC0 1.0，公共领域）——12 首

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

### 咖啡馆（Public Domain Mark 1.0）——1 首

- **来源**：archive.org  identifier `aporee_61003_70128`
- **标题**：Carrer del Rosari, 1, 03517 Beniardà, Alicante, Hiszpania - Cafe ambience
- **下载直链**：https://archive.org/download/aporee_61003_70128/whistler.mp3
- **许可**：Public Domain Mark 1.0（https://creativecommons.org/publicdomain/mark/1.0/ ，该录音已进入公共领域，可自由使用、无需署名）
- **文件**：`cafe.mp3`——原文件 270 秒、10,806,378 字节，2026-12-05 下载并 ffprobe 核验可解码；为控制体积，截取原文件第 60–120 秒、重编码为 160kbps MP3（60 秒、1,201,584 字节），截取不改变录音性质。

### 雷雨（CC0 1.0）——1 首

- **来源**：archive.org  identifier `rain-sounds-gentle-rain-thunderstorms`（合集许可 CC0 1.0）
- **标题**：Rain Sounds, Gentle Rain, Thunderstorms
- **下载直链**：https://archive.org/download/rain-sounds-gentle-rain-thunderstorms/rain-and-thunder-nature-sounds-7803.mp3
- **许可**：CC0 1.0 Universal（https://creativecommons.org/publicdomain/zero/1.0/ ，合集 licenseurl 核验）
- **文件**：`storm.mp3`——原文件完整下载，未剪辑：58.8 秒、1,881,652 字节，2026-12-05 下载并 ffprobe 核验可解码。

## 备选来源（未采用，仅记录）

- Pixabay 音效（Pixabay Content License，可商用、无需署名，如 Soft Rain 111154、Ocean Waves 112906/111362、Birds Forest Morning 15924、Campfire 119594）
- Freesound CC0 录音（下载需登录账号，本次未采用）

## UI 音效（SFX）——8 首（2026-12-06）

全部来自 Freesound.org，逐个打开声音页面核实为 **CC0 1.0 Universal（公共领域，可商用、可再分发、无需署名）**。作者栏仅作记录，CC0 不要求署名。

**下载方式说明**：Freesound 完整原文件下载需登录账号，本次使用的是网站公开的预览 MP3（`cdn.freesound.org/previews/…-lq.mp3`，与原录音同一作品、同一许可，仅码率较低）。其中 6 首小音效为 24kHz 立体声预览，2 首铃声为 48kHz 单声道预览；原文件多为 44.1–48kHz WAV。如需更高音质，可用免费账号登录 Freesound，按下方声音页面链接下载原文件替换（同一声音 ID）。

**处理说明（2026-12-06 仓库现状）**：仓库里保存的是 Freesound 公开预览的完整 MP3，不做离线裁剪；播放时由 `src/lib/sfx.ts` 按本表参数裁取片段并淡出（page-chime 取前 0.8s、0.5s 起淡出；timer-chime 取前 1.5s、1.0s 起淡出；jump-blip 取 0.27s 处 0.11s；error-thud 取 5.05s 处 0.13s；flow-tick 取开头 0.08s，均带末 30ms 淡出）。表格“用途 / 规格”里的时长与字节数是此前裁剪版的数据，仅描述实际播放的片段；磁盘上的完整预览文件体积更大（jump-blip 约 145KB、error-thud 约 285KB 等），属正常。8 个文件均可被浏览器解码。

| 文件 | 用途 / 规格 | 声音页面（来源 URL） | 作者 | 许可 | 原文件 / 备注 |
|---|---|---|---|---|---|
| click.mp3 | 轻点，0.048s，1,032 字节 | https://freesound.org/people/Breviceps/sounds/448086/ （Normal click） | Breviceps | CC0 1.0 | 原文件 WAV 0.048s；按钮点按实录 |
| page-chime.mp3 | 翻页单音，0.8s，13,836 字节 | https://freesound.org/people/Sadiquecat/sounds/791474/ （Bell 01 OS） | Sadiquecat | CC0 1.0 | 原文件 WAV 3.43s；真实小铃铛单次敲击，取前 0.8s、0.5s 起淡出 |
| bookmark-pop.mp3 | 钉住书签，0.172s，2,064 字节 | https://freesound.org/people/unfa/sounds/245645/ （Cartoon Pop (Clean)） | unfa | CC0 1.0 | 原文件 FLAC 0.171s；人口技 pop 声实录（Zoom H2） |
| timer-chime.mp3 | 定时结束，1.5s，25,121 字节 | https://freesound.org/people/Sadiquecat/sounds/791475/ （Bell 02 OS） | Sadiquecat | CC0 1.0 | 原文件 WAV 3.85s；另一只真实小铃铛单次敲击，取前 1.5s、1.0s 起淡出；与 page-chime 不是同一只铃 |
| chapter-done.mp3 | 读完一章，0.64s，4,752 字节 | https://freesound.org/people/ironcross32/sounds/582640/ （Long Rising Tones 02） | ironcross32 | CC0 1.0 | 原文件 WAV 0.64s；三音上行 + 延迟 + 高通滤波。**注意：作者描述为电子音色处理，非原声乐器录音**——已核对过真乐器替代方案（见下方），无更合适的三音上行实录，故采用此 CC0 社区素材；如坚持纯原声，可留空待以后替换 |
| jump-blip.mp3 | 跳转，0.110s，1,797 字节 | https://freesound.org/people/jcookvoice/sounds/609387/ （fun with fisher price xlophone.wav） | jcookvoice | CC0 1.0 | 原文件 WAV 16.27s；Fisher-Price 玩具木琴实录，取 0.27s 处单音、末 30ms 淡出；质心 5104Hz、高频占比 0.70（旧版 1956Hz / 0.16）。2026-12-06 替换：用户反馈上一版太闷 |
| error-thud.mp3 | 出错，0.130s，2,565 字节 | https://freesound.org/people/Sadiquecat/sounds/791105/ （Claves - NT5 and SM58 dual mono） | Sadiquecat | CC0 1.0 | 原文件 WAV 36.68s；Gewa 响棒实录（Tascam FR-AV2 + Rode NT5 / SM58），取 5.05s 处单次敲击、末 30ms 淡出；质心 4238Hz、高频占比 0.65（旧版 1975Hz / 0.23）。2026-12-06 替换：用户反馈上一版太闷 |
| flow-tick.mp3 | 逐行 tick（默认关），0.080s，1,677 字节 | https://freesound.org/people/Sadiquecat/sounds/742279/ （Ashboy34 - Temple block - Lunarlander 1969；原录音 https://freesound.org/people/ashboy34/sounds/544881/ ） | Sadiquecat（原录音 ashboy34） | CC0 1.0 | 原文件 WAV 1.21s；空心木块（硬塑 temple block）单次敲击实录，取开头 0.08s、末 30ms 淡出；峰值 1.00（旧版仅 0.032，几乎听不见）。2026-12-06 替换：用户反馈上一版太闷 |
| kitten-meow.mp3 | 开屏小猫叫，0.507s，5,448 字节 | https://freesound.org/people/Ineedfreesoundeffectspls/sounds/877613/ （tiny meow） | Ineedfreesoundeffectspls | CC0 1.0 | 原文件 WAV 0.507s；小猫咪单声"喵"实录，原样使用。2026-12-06 加入：用户想要开屏视频里有真实可爱小猫叫声；先用于开屏演示视频，如用户喜欢可再接到 App 开屏里 |
| window-creak.mp3 | 开窗木头咯吱声，0.8s，8,757 字节 | https://freesound.org/people/Alpaca_Audio/sounds/806587/ （wooden door creak8） | Alpaca_Audio | CC0 1.0 | 原文件 WAV 2.11s；老木门连续咯吱实录（"poor man's foley"），取 0.17–0.97s 一段、首 20ms 淡入、末 150ms 淡出。2026-12-06 加入：用户想要开屏窗户打开时有咯吱声 |

**许可全文**：CC0 1.0 Universal，https://creativecommons.org/publicdomain/zero/1.0/

### 找过但未采用的

- **juskiddink《Bell1.wav》**（15 公斤大钟单次敲击）：页面许可为 **CC-BY 4.0（需署名）**，不符合"免版权"要求，已排除。
- **Robo9418《Glockenspiel Jingles》**（CC0，真木琴旋律，12.4s）：已下载并做频谱 + 逐音分析，整段旋律里没有 0.4–1 秒内的三音上行琶音（前三音为同音重复后下行），无法裁出符合 chapter-done 规格的片段，未采用。
- **Qvantor 各套 UI/成功音效包**（Freesound）：作者注明全部用 Chisper 合成器制作、无录音采样，未采用。
- **Pixabay**：本次环境无法访问 pixabay.com（域名被策略屏蔽），未能打开页面核实许可与下载；如以后需要，可由用户在浏览器里手动下载 Pixabay Content License 的音效补入。

### 2026-12-06 被替换掉的上一版（用户听后反馈"好闷"）

- **jump-blip 旧版**：suspiciononline《MoCaSG_FXS03.mp3》（https://freesound.org/people/suspiciononline/sounds/49070/ ，CC0）——作者注明出自 Drumsynth 合成器程序；实测质心仅 1956Hz、高频占比 0.16，听感闷糊，已替换为玩具木琴实录单音。
- **error-thud 旧版**：OtisJames《thud.wav》（https://freesound.org/people/OtisJames/sounds/215162/ ，CC0）——撞墙闷响实录；实测质心 1975Hz、高频占比 0.23，低频闷响、攻击感弱，已替换为响棒实录单次敲击。
- **flow-tick 旧版**：lgnzimmsound《Toy Crank Tick Single》（https://freesound.org/people/lgnzimmsound/sounds/774640/ ，CC0）——玩具摇柄 tick 实录；频谱虽亮（质心 6493Hz）但峰值仅 0.032，音量上几乎听不见，已替换为 temple block 实录单次敲击。
