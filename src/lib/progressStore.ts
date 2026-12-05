// 进度本地缓存（v4.3 §1）：网页预览模式下没有 Tauri 后端，进度文件写不到
// 应用数据目录；此时把进度同时缓存在 localStorage，阅读记录与书签在
// 预览里也能重开仍在。App 端以后端文件为准，缓存只是兜底，不冲突。
import type { Progress } from "./types";

const KEY = (bookId: string) => `flowreader-progress-${bookId}`;

export function cacheProgress(p: Progress) {
  try {
    localStorage.setItem(KEY(p.book_id), JSON.stringify(p));
  } catch {
    /* 忽略 */
  }
}

export function readCachedProgress(bookId: string): Progress | null {
  try {
    const t = localStorage.getItem(KEY(bookId));
    if (!t) return null;
    const p = JSON.parse(t) as Progress;
    if (!p || typeof p.book_id !== "string") return null;
    return p;
  } catch {
    return null;
  }
}
