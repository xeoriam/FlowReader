// 界面语言：中文 / English 双语词典 + localStorage 持久化（默认中文）。
// 用法：模板里用 $dict.key（随语言切换立即更新）；事件处理/普通函数里用 t().key。
// 阅读内容（用户导入的文档、章节标题、节点标题/摘要）本身不翻译，只翻译界面。
// 开屏 Splash.svelte 不走这里（字标 FlowReader 本身就是英文）。
import { browser } from "$app/environment";
import { derived, get, writable } from "svelte/store";
import { AMBIENCE_DEFS } from "./ambience";

export type Lang = "zh" | "en";
export const LANG_KEY = "flowreader-lang";

function readInitial(): Lang {
  if (!browser) return "zh";
  try {
    return localStorage.getItem(LANG_KEY) === "en" ? "en" : "zh";
  } catch {
    return "zh";
  }
}

export const lang = writable<Lang>(readInitial());

export function setLang(l: Lang) {
  lang.set(l);
  try {
    localStorage.setItem(LANG_KEY, l);
  } catch {
    /* 忽略 */
  }
}

const zh = {
  langLabel: "界面语言",
  // ---------- 首页 ----------
  backendConnecting: "连接中…",
  backendOffline: "后端未连接（网页预览模式）",
  continueFallback: "继续阅读",
  todayGoal: "今日阅读 · 15 分钟目标",
  night: "夜间",
  continueReading: "继续阅读",
  readProgress: (pct: number, line: number, total: number) =>
    `已读 ${pct}% · 第 ${line} / ${total} 行`,
  bookMeta: (paras: number, chars: number) => `共 ${paras} 段 · 约 ${chars} 字`,
  continueFlow: "继续浮现阅读",
  speed: "倍速",
  wpm: (n: number) => `约 ${n} 字 / 分钟`,
  ambience: "氛围音",
  ambRainOn: "雨声 · 开",
  ambOff: "已关闭",
  ambTurnOff: "关闭",
  ambTurnOn: "开启",
  font: "字体",
  switchFont: "切换字体",
  shelf: "书架",
  bookCount: (n: number) => `${n} 本书`,
  backendStatus: "后端状态",
  historyTitle: "阅读记录",
  historyPara: (pos: number, total: number) => `读到第 ${pos} / ${total} 段 ·`,
  historyEmpty: "还没有阅读记录。开始读一会儿，这里会出现你读过的章节。",
  // ---------- 通用 ----------
  onOff: (on: boolean): string => (on ? "· 开" : "· 关"),
  onWord: "开",
  offWord: "关",
  pause: "暂停",
  resume: "继续",
  startFlow: "开始浮现",
  cancel: "取消",
  close: "关闭",
  retry: "重试",
  deleteWord: "删除",
  restore: "恢复",
  unknownReason: "未知原因",
  // ---------- 阅读页：状态与提示 ----------
  sleepChapter: "读完本章停",
  sleepLeftMin: (m: number) => `剩余 ${m} 分钟`,
  sleepLeftSec: (s: string) => `剩余 00:${s}`,
  bookFinished: "本书已读完",
  ambClosed: (label: string) => `${label}已关闭`,
  ambOpened: (label: string) => `${label}已打开`,
  ambFailed: (label: string) => `${label}启动失败：录音加载不到，请检查网络后重试`,
  ambMuted: "氛围音已全部静音",
  ambUnmuted: "氛围音已恢复",
  trialBusy: "正在试听…",
  trialOkSystem: "试听出声（系统语音）",
  trialOkEngine: (engine: string) => `试听出声（${engine}）`,
  trialFailed: (reason: string) => `试听失败：${reason}，请看诊断行`,
  nodeDeleted: "节点已删除，可在下方恢复",
  nodeRestored: "节点已恢复",
  exportNodes: (n: number, b: number) => `已导出 ${n} 个节点 + ${b} 个书签`,
  exportNodesOnly: "节点已导出为 JSON",
  importBadFormat: "导入失败：文件格式不对",
  importDone: (applied: number, bm: number, skipped: number) =>
    `已导入 ${applied} 个节点${bm ? ` + ${bm} 个书签` : ""}${skipped ? `，${skipped} 个不在本书中已跳过` : ""}`,
  importParseFail: "导入失败：文件解析出错",
  sleepSet: (m: number) => `已设置 ${m} 分钟后停止`,
  sleepChapterSet: "读完本章后停止",
  sleepCancelled: "已取消定时",
  sleepFired: "已定时停止，明天继续",
  nightOn: "夜间模式已开",
  nightOff: "夜间模式已关",
  nightAutoOn: "已开启按时间自动切换（22:00–07:00）",
  nightAutoOff: "已关闭自动切换",
  bookmarkExists: "这里已有书签",
  bookmarkAdded: (para: number) => `书签已加（第 ${para} 段）`,
  bookmarkDeleted: "书签已删除",
  bookmarkJump: (para: number) => `回到第 ${para} 段`,
  autoNextOn: "读完自动进下一章已开",
  autoNextOff: "读完自动进下一章已关",
  orbHidden: "悬浮球已隐藏，边缘轻扫或控制条按钮可唤回",
  orbShown: "悬浮球已显示",
  chapterDoneMinimal: "本章读完",
  docLoadFail: (e: string) => `文档加载失败：${e}`,
  // ---------- 阅读页：简约模式 ----------
  minAria: "简约阅读：点按暂停或继续，横滑快进",
  minHintPlaying: "流动中 · 点按暂停 · 横滑快进",
  minHintPaused: "已暂停 · 点按继续",
  orbAria: "简约模式菜单（按住可拖动）",
  readAloud: "朗读",
  nightMode: "夜间模式",
  cancelTimer: "取消定时",
  timerMin: (m: number) => `定时 ${m} 分钟`,
  hideOrb: "隐藏悬浮球",
  paraPos: (pos: number, total: number) => `第 ${pos} / ${total} 段`,
  paraSingle: (n: number) => `第 ${n} 段`,
  speedDown: "减速",
  speedUp: "加速",
  showOrb: "显示悬浮球",
  exitMinimal: "退出简约",
  // ---------- 阅读页：顶栏与控制条 ----------
  backShelf: "书架",
  toc: "目录",
  nodes: "节点",
  timer: "定时",
  minimal: "简约",
  loadingDoc: "正在加载文档…",
  diagRead: "朗读 · 引擎：",
  diagModel: "｜ 模型：",
  diagAudio: "｜ 音频：",
  diagNotStarted: "未开始",
  diagModelNotDownloaded: "未下载",
  diagAudioNotCreated: "未创建",
  diagHint: "请确认手机媒体音量已打开、未静音。点音色旁的“试听”可立即验证有没有声。",
  chapterDone: "已读完本章内容。",
  nextChapter: "下一章 · ",
  autoEnterIn: (s: string) => `${s} 秒后自动进入`,
  autoNextOffNote: "自动进章已关，点一下进入。",
  enterNext: "进入下一章",
  stayChapter: "留在本章",
  chapterSummary: "本章小结 · ",
  chapterDonePara: (total: number) => `本章 ${total} 段已读完`,
  viewChapterNodes: "查看本章节点",
  backFirstChapter: "回第一章",
  backShelf2: "回书架",
  nextChapterBtn: (title: string) => `下一章：${title}`,
  prevLine: "上一行",
  nextLine: "下一行",
  progressLine: (idx: number, total: number, pct: number) =>
    `第 ${idx} / ${total} 行 · ${pct}%`,
  speedWpm: (speed: string, wpm: number) => `倍速 ${speed}× · 约 ${wpm} 字/分钟`,
  ambienceAria: "氛围音",
  muteAll: "全部静音",
  unmuteAll: "取消静音",
  ambNote: "14 首全部为真实录音 · CC0 / 公共领域",
  volume: "音量",
  bookmarkBtn: "书签",
  fontSize: (n: number) => `字号 ${n}px`,
  fontSizeLabel: "字号",
  readLang: "朗读语言",
  ttsLangAuto: "自动",
  ttsLangZh: "中文",
  ttsLangEn: "英文",
  voiceTitle: "朗读音色（内置开源）",
  voiceZh: "中文",
  voiceEn: "英文",
  systemVoice: "系统语音",
  trialBtn: "试听",
  trialBusyBtn: "试听中…",
  voiceAbout:
    "音源：英文 Kokoro-82M（Apache 2.0）· 中文 Piper 华妍 / 英文 Lessac（MIT）。首次下载后离线可用；普通话音质弱于英语。",
  nightTitle: "夜读护眼",
  nightAutoBtn: "自动切换（22:00–07:00）",
  nightAbout:
    "暖色纸感背景，晚上背书不刺眼；22:00–07:00 可自动切换，手动开关优先于自动。",
  settingsTitle: "阅读设置",
  autoNextBtn: (on: boolean) => `读完自动进下一章 · ${on ? "开" : "关"}`,
  orbHideBtn: (hidden: boolean) => `隐藏悬浮球 · ${hidden ? "已隐藏" : "显示中"}`,
  settingsAbout:
    "自动进章：读完一章 3 秒后进入下一章，可随时取消。悬浮球隐藏后可用右边缘的小标签唤回。",
  // ---------- v5：音效与触觉 ----------
  soundTitle: "音效与触觉",
  sfxMasterBtn: (on: boolean) => `音效总开关 · ${on ? "开" : "关"}`,
  hapticBtn: (on: boolean) => `触觉反馈 · ${on ? "开" : "关"}`,
  sfxVolume: (pct: number) => `音效音量 ${pct}%`,
  sfxVolumeLabel: "音效音量",
  sfxOps: "操作音",
  sfxChapter: "章节提示音",
  sfxTimer: "定时结束音",
  sfxFlow: "流动 tick（默认关）",
  sfxAbout:
    "点按、切章、书签、定时都有真实录音音效；朗读时音效自动压低，不盖过人声。触觉反馈只在书签、切章、定时三处轻震，iOS 不支持时自动跳过。",
  readAloudToggle: "朗读开关",
  sleepTimerAria: "睡眠定时",
  nightAria: "夜间模式",
  expandDock: "展开控制条",
  // ---------- 阅读页：抽屉 ----------
  chaptersTab: "章节",
  nodesTab: (n: number) => `回顾节点（${n}）`,
  bookmarksTab: (n: number) => `书签（${n}）`,
  chapterParas: (n: number) => `${n} 段`,
  noChapters: "未检测到章节结构。",
  exportNodesBtn: "导出节点",
  importNodesBtn: "导入节点",
  nodesAbout:
    "改名、删除随进度保存；导出 JSON（含书签）可到另一台设备导入。云同步后续版本再做。",
  onlyChapter: (ch: string) => `只看“${ch}”`,
  allChapters: "× 全部",
  renameNodeAria: "重命名节点",
  renameAria: "改名",
  deleteNodeAria: "删除节点",
  noNodesChapter: "本章没有检测到图表。",
  deletedGroup: "已删除（可恢复）",
  restoreNodeAria: "恢复节点",
  bookmarksAbout:
    "在阅读页点“书签”按钮，把当前段存下来；书签随进度保存，导出 JSON 时与节点同一份。",
  bookmarkAria: "书签，左滑删除",
  bookmarkDefault: (para: number) => `第 ${para} 段书签`,
  bookmarkNotePlaceholder: "写一句备注",
  noteAria: "写一句备注",
  editNoteAria: "写备注",
  deleteBookmarkAria: "删除书签",
  noBookmarks: "还没有书签。在阅读页点“书签”按钮，把当前段存下来。",
  // ---------- 阅读页：睡眠定时面板 ----------
  sleepTitle: "睡眠定时",
  sleepMinOpt: (m: number) => `${m} 分钟后停止`,
  sleepCommon: "常用",
  sleepChapterOpt: "读完本章停",
  sleepCancel: "取消定时",
  // ---------- 相对时间（formatRecency） ----------
  today: "今天",
  yesterday: "昨天",
  monthDay: (m: number, d: number) => `${m}月${d}日`,
};

export type Dict = typeof zh;

const en: Dict = {
  langLabel: "Language",
  backendConnecting: "Connecting…",
  backendOffline: "Backend not connected (web preview)",
  continueFallback: "Continue reading",
  todayGoal: "Today's reading · 15-min goal",
  night: "Night",
  continueReading: "Continue reading",
  readProgress: (pct: number, line: number, total: number) =>
    `Read ${pct}% · Line ${line} of ${total}`,
  bookMeta: (paras: number, chars: number) => `${paras} paragraphs · about ${chars} chars`,
  continueFlow: "Continue flow reading",
  speed: "Speed",
  wpm: (n: number) => `About ${n} chars / min`,
  ambience: "Ambience",
  ambRainOn: "Rain · On",
  ambOff: "Off",
  ambTurnOff: "Turn off",
  ambTurnOn: "Turn on",
  font: "Font",
  switchFont: "Switch font",
  shelf: "Shelf",
  bookCount: (n: number) => `${n} ${n === 1 ? "book" : "books"}`,
  backendStatus: "Backend",
  historyTitle: "Reading history",
  historyPara: (pos: number, total: number) => `Para ${pos} of ${total} ·`,
  historyEmpty:
    "No reading history yet. Read a little and the chapters you've read will show up here.",
  onOff: (on: boolean) => (on ? "· On" : "· Off"),
  onWord: "On",
  offWord: "Off",
  pause: "Pause",
  resume: "Resume",
  startFlow: "Start flowing",
  cancel: "Cancel",
  close: "Close",
  retry: "Retry",
  deleteWord: "Delete",
  restore: "Restore",
  unknownReason: "unknown reason",
  sleepChapter: "Stop at chapter end",
  sleepLeftMin: (m: number) => `${m} min left`,
  sleepLeftSec: (s: string) => `00:${s} left`,
  bookFinished: "Book finished",
  ambClosed: (label: string) => `${label} off`,
  ambOpened: (label: string) => `${label} on`,
  ambFailed: (label: string) =>
    `${label} failed to start: recording couldn't load — check your connection and try again`,
  ambMuted: "Ambience muted",
  ambUnmuted: "Ambience restored",
  trialBusy: "Playing preview…",
  trialOkSystem: "Preview playing (system voice)",
  trialOkEngine: (engine: string) => `Preview playing (${engine})`,
  trialFailed: (reason: string) => `Preview failed: ${reason} — see diagnostics`,
  nodeDeleted: "Node deleted — restore it below",
  nodeRestored: "Node restored",
  exportNodes: (n: number, b: number) => `Exported ${n} nodes + ${b} bookmarks`,
  exportNodesOnly: "Nodes exported as JSON",
  importBadFormat: "Import failed: wrong file format",
  importDone: (applied: number, bm: number, skipped: number) =>
    `Imported ${applied} nodes${bm ? ` + ${bm} bookmarks` : ""}${skipped ? `, ${skipped} skipped (not in this book)` : ""}`,
  importParseFail: "Import failed: couldn't parse the file",
  sleepSet: (m: number) => `Timer set: stop in ${m} min`,
  sleepChapterSet: "Will stop at chapter end",
  sleepCancelled: "Timer cancelled",
  sleepFired: "Timer stopped — continue tomorrow",
  nightOn: "Night mode on",
  nightOff: "Night mode off",
  nightAutoOn: "Auto night mode on (22:00–07:00)",
  nightAutoOff: "Auto night mode off",
  bookmarkExists: "There's already a bookmark here",
  bookmarkAdded: (para: number) => `Bookmark added (para ${para})`,
  bookmarkDeleted: "Bookmark deleted",
  bookmarkJump: (para: number) => `Back to para ${para}`,
  autoNextOn: "Auto-advance to next chapter on",
  autoNextOff: "Auto-advance to next chapter off",
  orbHidden: "Floating ball hidden — swipe from the edge or use the control bar to bring it back",
  orbShown: "Floating ball shown",
  chapterDoneMinimal: "Chapter finished",
  docLoadFail: (e: string) => `Failed to load document: ${e}`,
  minAria: "Minimal reading: tap to pause or continue, swipe to seek",
  minHintPlaying: "Flowing · tap to pause · swipe to seek",
  minHintPaused: "Paused · tap to continue",
  orbAria: "Minimal mode menu (hold to drag)",
  readAloud: "Read aloud",
  nightMode: "Night mode",
  cancelTimer: "Cancel timer",
  timerMin: (m: number) => `Timer ${m} min`,
  hideOrb: "Hide floating ball",
  paraPos: (pos: number, total: number) => `Para ${pos} of ${total}`,
  paraSingle: (n: number) => `Para ${n}`,
  speedDown: "Slow down",
  speedUp: "Speed up",
  showOrb: "Show floating ball",
  exitMinimal: "Exit minimal",
  backShelf: "Shelf",
  toc: "Contents",
  nodes: "Nodes",
  timer: "Timer",
  minimal: "Minimal",
  loadingDoc: "Loading document…",
  diagRead: "Read aloud · Engine:",
  diagModel: " | Model:",
  diagAudio: " | Audio:",
  diagNotStarted: "Not started",
  diagModelNotDownloaded: "Not downloaded",
  diagAudioNotCreated: "Not created",
  diagHint:
    "Make sure your phone's media volume is on and not muted. Tap “Preview” next to a voice to check for sound right away.",
  chapterDone: "You've finished this chapter.",
  nextChapter: "Next chapter · ",
  autoEnterIn: (s: string) => `Auto-advance in ${s}s`,
  autoNextOffNote: "Auto-advance is off — tap to enter.",
  enterNext: "Enter next chapter",
  stayChapter: "Stay in this chapter",
  chapterSummary: "Chapter summary · ",
  chapterDonePara: (total: number) => `All ${total} paragraphs in this chapter are done`,
  viewChapterNodes: "View chapter nodes",
  backFirstChapter: "Back to chapter 1",
  backShelf2: "Back to shelf",
  nextChapterBtn: (title: string) => `Next: ${title}`,
  prevLine: "Previous line",
  nextLine: "Next line",
  progressLine: (idx: number, total: number, pct: number) =>
    `Line ${idx} of ${total} · ${pct}%`,
  speedWpm: (speed: string, wpm: number) => `Speed ${speed}× · about ${wpm} chars/min`,
  ambienceAria: "Ambience",
  muteAll: "Mute all",
  unmuteAll: "Unmute",
  ambNote: "All 14 are real recordings · CC0 / public domain",
  volume: "volume",
  bookmarkBtn: "Bookmark",
  fontSize: (n: number) => `Font size ${n}px`,
  fontSizeLabel: "Font size",
  readLang: "Read-aloud language",
  ttsLangAuto: "Auto",
  ttsLangZh: "Chinese",
  ttsLangEn: "English",
  voiceTitle: "Read-aloud voices (built-in open source)",
  voiceZh: "Chinese",
  voiceEn: "English",
  systemVoice: "System voice",
  trialBtn: "Preview",
  trialBusyBtn: "Previewing…",
  voiceAbout:
    "Voices: English Kokoro-82M (Apache 2.0) · Chinese Piper Huayan / English Lessac (MIT). Works offline after the first download; Mandarin quality is weaker than English.",
  nightTitle: "Night reading",
  nightAutoBtn: "Auto switch (22:00–07:00)",
  nightAbout:
    "Warm paper-like background, gentle on the eyes at night; auto-switches 22:00–07:00, manual toggle takes priority.",
  settingsTitle: "Reading settings",
  autoNextBtn: (on: boolean) => `Auto-advance to next chapter · ${on ? "On" : "Off"}`,
  orbHideBtn: (hidden: boolean) => `Hide floating ball · ${hidden ? "Hidden" : "Shown"}`,
  settingsAbout:
    "Auto-advance: enters the next chapter 3s after finishing one; cancel anytime. After hiding the floating ball, bring it back with the small tab on the right edge.",
  soundTitle: "Sound & haptics",
  sfxMasterBtn: (on: boolean) => `Sound effects · ${on ? "On" : "Off"}`,
  hapticBtn: (on: boolean) => `Haptics · ${on ? "On" : "Off"}`,
  sfxVolume: (pct: number) => `SFX volume ${pct}%`,
  sfxVolumeLabel: "SFX volume",
  sfxOps: "UI sounds",
  sfxChapter: "Chapter chimes",
  sfxTimer: "Timer chime",
  sfxFlow: "Flow tick (off by default)",
  sfxAbout:
    "Taps, chapter changes, bookmarks and the sleep timer use real recorded sounds; they duck automatically while reading aloud so they never cover the voice. Haptics only buzz on bookmark, chapter change and timer fire, and are skipped on iOS.",
  readAloudToggle: "Read-aloud toggle",
  sleepTimerAria: "Sleep timer",
  nightAria: "Night mode",
  expandDock: "Expand controls",
  chaptersTab: "Chapters",
  nodesTab: (n: number) => `Review nodes (${n})`,
  bookmarksTab: (n: number) => `Bookmarks (${n})`,
  chapterParas: (n: number) => `${n} paras`,
  noChapters: "No chapter structure detected.",
  exportNodesBtn: "Export nodes",
  importNodesBtn: "Import nodes",
  nodesAbout:
    "Renames and deletions save with your progress; export JSON (with bookmarks) to import on another device. Cloud sync comes later.",
  onlyChapter: (ch: string) => `Only “${ch}”`,
  allChapters: "× All",
  renameNodeAria: "Rename node",
  renameAria: "Rename",
  deleteNodeAria: "Delete node",
  noNodesChapter: "No charts or tables detected in this chapter.",
  deletedGroup: "Deleted (restorable)",
  restoreNodeAria: "Restore node",
  bookmarksAbout:
    "Tap “Bookmark” on the reading page to save the current paragraph; bookmarks save with your progress and export in the same JSON as nodes.",
  bookmarkAria: "Bookmark — swipe left to delete",
  bookmarkDefault: (para: number) => `Para ${para} bookmark`,
  bookmarkNotePlaceholder: "Write a note",
  noteAria: "Write a note",
  editNoteAria: "Edit note",
  deleteBookmarkAria: "Delete bookmark",
  noBookmarks:
    "No bookmarks yet. Tap “Bookmark” on the reading page to save the current paragraph.",
  sleepTitle: "Sleep timer",
  sleepMinOpt: (m: number) => `Stop in ${m} min`,
  sleepCommon: "Common",
  sleepChapterOpt: "Stop at chapter end",
  sleepCancel: "Cancel timer",
  today: "Today",
  yesterday: "Yesterday",
  monthDay: (m: number, d: number) => `${m}/${d}`,
};

const DICT: Record<Lang, Dict> = { zh, en };

export const dict = derived(lang, ($lang) => DICT[$lang]);

/** 在事件处理/普通函数里取当前词典（模板里直接用 $dict）。 */
export function t(): Dict {
  return get(dict);
}

// ---------- 字体名（中/英） ----------
const FONT_NAMES: Record<string, { zh: string; en: string }> = {
  song: { zh: "宋体", en: "Songti" },
  hei: { zh: "黑体", en: "Heiti" },
  kai: { zh: "楷体", en: "Kaiti" },
  yuan: { zh: "圆体", en: "Yuanti" },
};

/** 字体显示名（中文界面显示“宋体”，英文界面显示“Songti”）。 */
export function fontLabel(key: string, l: Lang = get(lang)): string {
  return FONT_NAMES[key]?.[l] ?? key;
}

// ---------- 氛围音名（中/英；中文名取自 ambience.ts 的原始定义） ----------
const AMB_EN: Record<string, { label: string; hint: string }> = {
  rain: { label: "Rain", hint: "Real recording · CC0" },
  wind: { label: "Wind", hint: "Real recording · CC0" },
  ocean: { label: "Ocean waves", hint: "Real recording · CC0" },
  fire: { label: "Campfire", hint: "Real recording · CC0" },
  forest: { label: "Forest", hint: "Real recording · CC0" },
  river: { label: "Stream", hint: "Real recording · CC0" },
  cave: { label: "Cave", hint: "Real recording · CC0" },
  night: { label: "Summer night", hint: "Crickets · Real recording · CC0" },
  desert: { label: "Desert wind", hint: "Real recording · CC0" },
  city: { label: "City night", hint: "Real recording · CC0" },
  dungeon: { label: "Dungeon", hint: "Real recording · CC0" },
  roof: { label: "Rain on roof", hint: "Real recording · CC0" },
  cafe: { label: "Café", hint: "Real recording · Public domain" },
  storm: { label: "Thunderstorm", hint: "Real recording · CC0" },
};

/** 氛围音显示名（按当前界面语言）。 */
export function ambLabel(id: string, l: Lang = get(lang)): string {
  const def = AMBIENCE_DEFS.find((d) => d.id === id);
  if (!def) return id;
  return l === "en" ? (AMB_EN[id]?.label ?? def.label) : def.label;
}

/** 氛围音提示（按当前界面语言）。 */
export function ambHint(id: string, l: Lang = get(lang)): string {
  const def = AMBIENCE_DEFS.find((d) => d.id === id);
  if (!def) return "";
  return l === "en" ? (AMB_EN[id]?.hint ?? def.hint) : def.hint;
}

// ---------- 诊断行 / 模型下载标签（tts.ts 与 ambience.ts 产出的中文状态，展示时映射） ----------
// tts.ts / ambience.ts 不改；这里只做展示层映射，未知文本原样透传。
const DIAG_EXACT: [string, string][] = [
  ["未开始", "Not started"],
  ["系统语音", "System voice"],
  ["未下载", "Not downloaded"],
  ["已下载", "Downloaded"],
  ["下载中…", "Downloading…"],
  ["未创建", "Not created"],
  ["已就绪", "Ready"],
  ["被浏览器暂停", "Paused by browser"],
  ["未知音色", "Unknown voice"],
  ["网络连接失败，模型下载不到（请检查网络后重试）", "Network failed — model couldn't download (check your connection and retry)"],
  ["模型文件未找到（可能已被移动）", "Model file not found (it may have moved)"],
  ["浏览器存储空间不足，模型缓存失败", "Not enough browser storage — model cache failed"],
  ["浏览器不支持 WebAssembly 推理", "This browser doesn't support WebAssembly inference"],
  ["内置音源加载失败（未知原因）", "Built-in voice failed to load (unknown reason)"],
  ["音频上下文被浏览器暂停：请点按页面后重试", "Audio was paused by the browser — tap the page and try again"],
  ["正在下载英文语音模型（约 90MB，仅第一次）", "Downloading English voice model (about 90MB, first time only)"],
  ["正在下载中文语音模型华妍（约 60MB，仅第一次）", "Downloading Chinese voice model Huayan (about 60MB, first time only)"],
  ["正在下载英文语音模型 Lessac（约 60MB，仅第一次）", "Downloading English voice model Lessac (about 60MB, first time only)"],
];

const DIAG_PREFIX: [string, string][] = [
  ["内置音源加载失败：", "Built-in voice failed to load: "],
  ["正在下载英文语音模型（约 90MB，仅第一次）", "Downloading English voice model (about 90MB, first time only)"],
  ["正在下载中文语音模型华妍（约 60MB，仅第一次）", "Downloading Chinese voice model Huayan (about 60MB, first time only)"],
  ["正在下载英文语音模型 Lessac（约 60MB，仅第一次）", "Downloading English voice model Lessac (about 60MB, first time only)"],
];

/** 把 tts/ambience 产出的中文诊断文本映射为英文；中文界面原样返回，未知文本原样透传。 */
export function diagText(s: string | null | undefined, l: Lang = get(lang)): string {
  if (s == null) return "";
  if (l === "zh") return s;
  for (const [from, to] of DIAG_EXACT) {
    if (s === from) return to;
  }
  for (const [from, to] of DIAG_PREFIX) {
    if (s.startsWith(from)) return to + s.slice(from.length);
  }
  const m = /^下载中 (\d+)%$/.exec(s);
  if (m) return `Downloading ${m[1]}%`;
  return s;
}
