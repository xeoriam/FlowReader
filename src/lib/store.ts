// 首页与阅读视图共享的轻量状态：已加载的文档与书架。
import { writable } from "svelte/store";
import type { BookInfo, FlowDocument } from "./types";

export const currentDoc = writable<FlowDocument | null>(null);
export const currentBook = writable<BookInfo | null>(null);
