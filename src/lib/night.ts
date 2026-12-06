// 夜间护眼模式（v4.2 §4）：主题开关与自动切换。
// 主题通过 <html data-theme="night"> 生效，配色变量见 app.css；
// 这里只管偏好读写与应用，样式在 CSS。

export const NIGHT_KEY = "flowreader-night";
export const NIGHT_AUTO_KEY = "flowreader-night-auto";

/** 自动切换时段：默认 22:00–07:00。 */
export function isNightHour(d = new Date()): boolean {
  const h = d.getHours();
  return h >= 22 || h < 7;
}

function readPref(key: string, fallback: boolean): boolean {
  try {
    const v = localStorage.getItem(key);
    if (v === null) return fallback;
    return v === "1";
  } catch {
    return fallback;
  }
}

function writePref(key: string, v: boolean) {
  try {
    localStorage.setItem(key, v ? "1" : "0");
  } catch {
    /* 忽略 */
  }
}

export function getNightManual(): boolean {
  return readPref(NIGHT_KEY, false);
}

export function getNightAuto(): boolean {
  return readPref(NIGHT_AUTO_KEY, false);
}

/** 按当前偏好算出是否夜间：自动开启时按时间，否则按手动开关。 */
export function resolveNight(): boolean {
  return getNightAuto() ? isNightHour() : getNightManual();
}

/** 把主题应用到 <html>；返回当前是否夜间。 */
export function applyNightTheme(): boolean {
  const night = resolveNight();
  try {
    document.documentElement.dataset.theme = night ? "night" : "light";
  } catch {
    /* 忽略 */
  }
  return night;
}

/** v5：切换主题时给 <html> 挂 350ms 的过渡类，避免夜间模式切换闪白。 */
function animateThemeChange() {
  try {
    const el = document.documentElement;
    el.classList.add("theme-anim");
    setTimeout(() => el.classList.remove("theme-anim"), 360);
  } catch {
    /* 忽略 */
  }
}

/** 手动开关：设定夜间与否，并关闭自动（手动优先）。 */
export function setNightManual(v: boolean): boolean {
  writePref(NIGHT_KEY, v);
  writePref(NIGHT_AUTO_KEY, false);
  animateThemeChange();
  return applyNightTheme();
}

/** 自动切换开关：开启后按时间判定，关闭后回到手动值。 */
export function setNightAuto(v: boolean): boolean {
  writePref(NIGHT_AUTO_KEY, v);
  animateThemeChange();
  return applyNightTheme();
}
