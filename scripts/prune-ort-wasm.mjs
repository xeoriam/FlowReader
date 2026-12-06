// postbuild：onnxruntime-web 的 wasm（约 49MB）在 vite build 时会被一并产出，
// 但运行时统一从 jsDelivr 加载（见 src/lib/tts.ts 的 ORT_WASM_CDN），
// 本地副本永远用不到。构建后删掉，别打进安装包（v5 包体瘦身）。
import { existsSync, readdirSync, rmSync, statSync } from "node:fs";
import { join } from "node:path";

const dir = join(process.cwd(), "build", "_app", "immutable", "assets");
if (existsSync(dir)) {
  let freed = 0;
  for (const f of readdirSync(dir)) {
    if (!f.endsWith(".wasm")) continue;
    const p = join(dir, f);
    freed += statSync(p).size;
    rmSync(p);
  }
  console.log(
    `[postbuild] pruned ${(freed / 1024 / 1024).toFixed(1)} MB of unused ORT wasm`,
  );
}
