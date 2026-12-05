// prebuild：把 Piper 的 G2P wasm 模块从 node_modules 拷到 static/piper/，
// 让 vite build 一并打进产物。60MB 的 .wasm 不进 git（见 .gitignore），
// CI 与预览构建时由这一步自动恢复。
import { cpSync, existsSync, mkdirSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const from = resolve(root, "node_modules/piper-plus/dist/rust-wasm");
const to = resolve(root, "static/piper");
mkdirSync(to, { recursive: true });
for (const f of ["piper_plus_wasm.js", "piper_plus_wasm_bg.wasm"]) {
  const src = resolve(from, f);
  const dst = resolve(to, f);
  if (!existsSync(dst)) cpSync(src, dst);
}
console.log("[prebuild] piper wasm ready in static/piper/");
