// 极简线条图标集（v3 §5，v4 补新声音图标）：全部 1.5px 描边、圆角端点/连接、24×24 视口、
// 单色 currentColor（默认深灰 #1A1A1A，激活态由调用方设为橙色 #FF7A45）。
// 彻底不用 emoji、不使用填充色块。

export type IconName =
  | "play"
  | "pause"
  | "chevron-up"
  | "chevron-left"
  | "chevron-right"
  | "x"
  | "edit"
  | "book"
  | "bookmark"
  | "landscape"
  | "font"
  | "tts"
  | "minimal"
  | "focus"
  | "mute"
  | "volume"
  | "rain"
  | "ocean"
  | "fire"
  | "wind"
  | "forest"
  | "river"
  | "cave"
  | "night"
  | "desert"
  | "city"
  | "dungeon"
  | "roof"
  | "storm"
  | "cafe"
  | "speed"
  | "settings"
  | "orb"
  | "minus"
  | "plus"
  | "table"
  | "image"
  | "download"
  | "check"
  | "list"
  | "timer"
  | "sun"
  | "upload"
  | "restore"
  | "history";

export const ICON_PATHS: Record<IconName, string> = {
  // 播放：空心三角
  play: '<path d="M8 5.5v13l11-6.5z"/>',
  // 暂停：两条竖线
  pause: '<path d="M9 5v14M15 5v14"/>',
  "chevron-up": '<path d="M5.5 14.5 12 8l6.5 6.5"/>',
  "chevron-left": '<path d="M14.5 5.5 8 12l6.5 6.5"/>',
  "chevron-right": '<path d="M9.5 5.5 16 12l-6.5 6.5"/>',
  x: '<path d="M6 6l12 12M18 6 6 18"/>',
  // 改名：斜铅笔
  edit: '<path d="M14.5 4.5l5 5L8 21H3v-5z"/><path d="M12.5 6.5l5 5"/>',
  // 书架/目录：翻开的书
  book: '<path d="M5 4.5A1.5 1.5 0 0 1 6.5 3H19v15H6.5A1.5 1.5 0 0 0 5 19.5z"/><path d="M5 19.5V4.5"/><path d="M19 18v3H6.5"/>',
  // 回顾节点：书签
  bookmark: '<path d="M7 3.5h10V21l-5-3.5L7 21z"/>',
  // 横竖屏：宽屏 + 两点
  landscape: '<rect x="2.5" y="6" width="19" height="12" rx="2"/><path d="M7.5 10.5h.01M12 10.5h.01"/>',
  // 字体：线条字母 A
  font: '<path d="M5 19 12 5l7 14"/><path d="M7.5 13.5h9"/>',
  // 朗读：对话框 + 两行字
  tts: '<path d="M4 5h16v11H9l-5 4z"/><path d="M8 9.5h8M8 12.5h5"/>',
  // 简约模式：一条横线
  minimal: '<path d="M4 12h16"/>',
  // 专注：十字准星
  focus: '<circle cx="12" cy="12" r="7"/><circle cx="12" cy="12" r="2.2"/><path d="M12 2.5v3M12 18.5v3M2.5 12h3M18.5 12h3"/>',
  // 静音：喇叭 + 叉
  mute: '<path d="M4 9.5v5h3.5L12 19V5L7.5 9.5z"/><path d="M16 9.5l5 5M21 9.5l-5 5"/>',
  volume: '<path d="M4 9.5v5h3.5L12 19V5L7.5 9.5z"/><path d="M15.5 9.5a4 4 0 0 1 0 5M18 7a7.5 7.5 0 0 1 0 10"/>',
  // 雨声：云 + 三滴斜线雨
  rain: '<path d="M7 14.5a4.5 4.5 0 1 1 .8-8.9A5.5 5.5 0 0 1 18.5 8.5 3.3 3.3 0 0 1 17.5 14.5z"/><path d="M8.5 17.5 7.5 20M12.5 17.5l-1 2.5M16.5 17.5l-1 2.5"/>',
  // 海浪：两道浪线
  ocean: '<path d="M3 8.5c2.5 0 2.5 2.5 5 2.5s2.5-2.5 5-2.5 2.5 2.5 5 2.5 2.5-2.5 3-2.5"/><path d="M3 14c2.5 0 2.5 2.5 5 2.5s2.5-2.5 5-2.5 2.5 2.5 5 2.5 2.5-2.5 3-2.5"/>',
  // 篝火：两笔火焰弧线
  fire: '<path d="M12 3.5c.9 2.4-.4 3.9-1.7 5.1C9.1 9.8 8.5 11 8.5 12.5a3.8 3.8 0 0 0 7.6.3c0-1.5-.8-2.7-1.7-3.8-.3.9-.8 1.4-1.5 1.7.2-2.2-.2-4.7-.9-7.2z"/>',
  // 风声：三道风线
  wind: '<path d="M3 8h9a2.5 2.5 0 1 0-2.4-3.2M3 12.5h13a2.5 2.5 0 1 1-2.4 3.2M3 17h6a2 2 0 1 1-1.9 2.6"/>',
  // 森林/鸟鸣：两道飞鸟弧线
  forest: '<path d="M3 15c2.5-2.8 5-2.8 7.5-.3 2-2.5 4.5-2.5 7-1"/><path d="M8.5 8.5c1.2-1.8 3-2.4 4.8-1.8"/>',
  // 溪流：三道水纹
  river: '<path d="M3 7.5c2.5 0 2.5 2.5 5 2.5s2.5-2.5 5-2.5 2.5 2.5 5 2.5 2.5-2.5 3-2.5"/><path d="M3 13.5c2.5 0 2.5 2.5 5 2.5s2.5-2.5 5-2.5 2.5 2.5 5 2.5 2.5-2.5 3-2.5"/><path d="M3 19c2.5 0 2.5 2 5 2s2.5-2 5-2 2.5 2 5 2 2.5-2 3-2"/>',
  // 洞穴：拱形洞口 + 一滴水
  cave: '<path d="M4 20V12a8 8 0 0 1 16 0v8"/><path d="M12 12.5v2.5"/><circle cx="12" cy="18" r="0.6"/>',
  // 夏夜：月牙 + 两颗星
  night: '<path d="M19.5 13.5A8 8 0 1 1 10.5 4.5a6.5 6.5 0 0 0 9 9z"/><path d="M17 4.5l.6 1.6 1.6.6-1.6.6L17 8.9l-.6-1.6-1.6-.6 1.6-.6z"/>',
  // 沙漠风：沙丘弧线 + 太阳
  desert: '<path d="M3 17c3-3.5 6-3.5 9-1s6 1 9-1.5"/><circle cx="17.5" cy="7" r="2.8"/><path d="M3 21h18"/>',
  // 城市夜：三栋楼 + 窗光
  city: '<path d="M4 20V9.5h5V20M9.5 20v-11h5.5v11M15.5 20v-7H20V20"/><path d="M3 20h18"/><path d="M6 12.5h.01M12 11h.01M17.5 15.5h.01"/>',
  // 地牢：尖拱门 + 锁孔
  dungeon: '<path d="M5 20V10.5L12 4l7 6.5V20"/><path d="M9.5 20v-5.5h5V20"/><circle cx="12" cy="11" r="1"/>',
  // 屋檐雨：屋顶 + 两滴雨
  roof: '<path d="M3.5 11 12 4l8.5 7"/><path d="M6 9.5V20h12V9.5"/><path d="M9 13.5 8.3 15.5M13.5 13.5l-.7 2M17.5 13.5l-.7 2"/>',
  // 雷雨：云 + 闪电
  storm: '<path d="M7 13.5a4.5 4.5 0 1 1 .8-8.9A5.5 5.5 0 0 1 18.5 7.5 3.3 3.3 0 0 1 17.5 13.5z"/><path d="M12.5 14.5 10 19.5h3L11.5 22.5"/>',
  // 咖啡馆：杯子 + 杯耳 + 两缕蒸汽
  cafe: '<path d="M5 9.5h11V15a4 4 0 0 1-4 4H9a4 4 0 0 1-4-4z"/><path d="M16 10.5h1.5a2.5 2.5 0 0 1 0 5H16"/><path d="M8.5 6c0-1.2.9-1.3.9-2.5M12.5 6c0-1.2.9-1.3.9-2.5"/>',
  // 倍速：仪表 + 指针
  speed: '<path d="M5 19a9 9 0 1 1 14 0"/><path d="M12 14.5 16 10.5"/><circle cx="12" cy="14.5" r="1.3"/>',
  // 设置：圆心 + 八根短辐
  settings: '<circle cx="12" cy="12" r="3"/><path d="M12 2.8v2.6M12 18.6v2.6M2.8 12h2.6M18.6 12h2.6M5.5 5.5l1.8 1.8M16.7 16.7l1.8 1.8M18.5 5.5l-1.8 1.8M7.3 16.7l-1.8 1.8"/>',
  // 悬浮球：外圈 + 圆心
  orb: '<circle cx="12" cy="12" r="8"/><circle cx="12" cy="12" r="2.4"/>',
  minus: '<path d="M5 12h14"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
  // 表格
  table: '<rect x="4" y="4" width="16" height="16" rx="2"/><path d="M4 10h16M4 15h16M10 10v10M15 10v10"/>',
  // 图片
  image: '<rect x="3.5" y="4.5" width="17" height="15" rx="2"/><circle cx="9" cy="10" r="1.8"/><path d="M4 18l5-5 3.5 3.5L16 13l4 4"/>',
  download: '<path d="M12 4v11M7.5 11 12 15.5 16.5 11"/><path d="M4.5 19.5h15"/>',
  check: '<path d="M5 12.5l4.5 4.5L19 7.5"/>',
  // 章节列表
  list: '<path d="M8.5 6.5h11M8.5 12h11M8.5 17.5h11"/><circle cx="4.5" cy="6.5" r="1"/><circle cx="4.5" cy="12" r="1"/><circle cx="4.5" cy="17.5" r="1"/>',
  // 睡眠定时：表盘 + 指针
  timer: '<circle cx="12" cy="13" r="8"/><path d="M12 9.5V13l2.5 2M9.5 2.5h5"/>',
  // 白天/日间：太阳 + 光线
  sun: '<circle cx="12" cy="12" r="4"/><path d="M12 2.8v2.4M12 18.8v2.4M2.8 12h2.4M18.8 12h2.4M5.5 5.5l1.7 1.7M16.8 16.8l1.7 1.7M18.5 5.5l-1.7 1.7M7.2 16.8l-1.7 1.7"/>',
  // 导入：上箭头 + 底线
  upload: '<path d="M12 15.5V4M7.5 8.5 12 4l4.5 4.5"/><path d="M4.5 19.5h15"/>',
  // 恢复：逆时针回旋箭头
  restore: '<path d="M4.5 9.5A8 8 0 1 1 4 13.5"/><path d="M4.5 4.5v5h5"/>',
  // 阅读记录：表盘 + 逆时针箭头 + 指针
  history:
    '<path d="M3.8 12a8.2 8.2 0 1 1 2.4 5.8"/><path d="M3.8 12H2.2"/><path d="M12 7.5V12l3 2"/>',
};
