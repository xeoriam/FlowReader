// prebuild：清掉旧构建留下的 static/piper/（约 60MB 的 G2P wasm）。
// v5 起 Piper wasm 改为首次需要时从 CDN 下载（见 src/lib/tts.ts 的 PIPER_WASM_CDN），
// 不再随包分发；这个目录是 gitignore 的生成物，留着会被 vite 一并打进安装包。
import { existsSync, rmSync } from "node:fs";
import { join } from "node:path";

const dir = join(process.cwd(), "static", "piper");
if (existsSync(dir)) {
  rmSync(dir, { recursive: true, force: true });
  console.log("[prebuild] removed stale static/piper (wasm now loads from CDN on demand)");
}
