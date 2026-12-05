// 焦点单步推进器测试（v4 §3）：node scripts/focus-stepper.test.ts
// Node 24 可直接运行 .ts（类型擦除）；reader.ts 为纯逻辑，无 DOM 依赖。
import {
  FocusStepper,
  formatRecency,
  snapWordWindow,
  splitFocusUnits,
  stepToward,
} from "../src/lib/reader.ts";

let failures = 0;
function check(name: string, cond: boolean, detail = "") {
  if (cond) {
    console.log(`  ok - ${name}`);
  } else {
    failures++;
    console.log(`  FAIL - ${name} ${detail}`);
  }
}

console.log("stepToward：");
check("向前一次只走 1", stepToward(3, 10) === 4);
check("向后一次只走 1", stepToward(10, 3) === 9);
check("到达目标不动", stepToward(5, 5) === 5);
check("相邻一步到位", stepToward(7, 8) === 8);

console.log("FocusStepper 单步追赶：");
{
  const seen: number[] = [];
  const s = new FocusStepper(100, (i) => seen.push(i));
  s.reset(0);
  seen.length = 0; // reset 自身触发一次 onStep，清掉
  s.setTarget(50); // 目标一次跳 50 格
  s.stop(); // 停掉定时器，手动 tick，测试可控
  let ticks = 0;
  while (s.tick() && ticks < 200) ticks++;
  check("走到目标 50", s.current === 50, `current=${s.current}`);
  check("共 50 步", ticks === 50, `ticks=${ticks}`);
  const maxDelta = Math.max(...seen.slice(1).map((v, i) => Math.abs(v - seen[i])));
  check("每步最多移动 1", maxDelta === 1, `maxDelta=${maxDelta}`);
  check("单调递增无跳变", seen.every((v, i) => i === 0 || v === seen[i - 1] + 1));
  s.dispose();
}

console.log("FocusStepper 3.0× 模拟（onTime 目标大跳）：");
{
  const seen: number[] = [];
  const s = new FocusStepper(60, (i) => seen.push(i));
  s.reset(0);
  seen.length = 0;
  // 模拟 3.0× 下 onTime 回调：目标 0 → 18 → 41 → 59（音频进度跳变）
  for (const t of [18, 41, 59]) {
    s.setTarget(t);
    s.stop();
    let guard = 0;
    while (s.tick() && guard++ < 200) {
      /* 手动追赶 */
    }
  }
  check("最终到达 59", s.current === 59, `current=${s.current}`);
  const maxDelta = Math.max(...seen.slice(1).map((v, i) => Math.abs(v - seen[i])));
  check("全程每步最多移动 1", maxDelta === 1, `maxDelta=${maxDelta}`);
  check("无跳段：覆盖全部中间单元", seen.length === 59, `seen=${seen.length}`);
  s.dispose();
}

console.log("FocusStepper 换行 reset：");
{
  const s = new FocusStepper(20);
  s.reset(0);
  s.setTarget(15);
  s.stop();
  while (s.tick()) {
    /* 走到 15 */
  }
  s.setTotal(8); // 换到只有 8 个单元的新行
  s.reset(0);
  check("换行后落在新行首字", s.current === 0 && s.target === 0);
  check("新行总单元数已更新", s.total === 8);
  s.dispose();
}

console.log("splitFocusUnits 回归（v4.1 §2：中文每单元 1–2 字）：");
{
  const units = splitFocusUnits("意识是人脑的机能和属性，Hello world!");
  check(
    "中文按词切 1–2 字、英文逐词",
    JSON.stringify(units) ===
      JSON.stringify(["意识", "是", "人脑", "的", "机能", "和", "属性，", "Hello", "world!"]),
    JSON.stringify(units),
  );
  const units2 = splitFocusUnits("世界是物质的，物质是运动的。");
  check(
    "第二例按词切分",
    JSON.stringify(units2) ===
      JSON.stringify(["世界", "是", "物质", "的，", "物质", "是", "运动", "的。"]),
    JSON.stringify(units2),
  );
  // 硬性不变量：任一单元的中文字数 ≤ 2（长段落抽查，含政治笔记原文）。
  const para =
    "物质是标志客观实在的哲学范畴，这种客观实在是人通过感觉感知的，它不依赖于我们的感觉而存在，为我们的感觉所复写、摄影、反映。";
  const units3 = splitFocusUnits(para);
  const cjkCount = (u: string) => [...u].filter((c) => /[\u4e00-\u9fff]/.test(c)).length;
  check(
    "长段落每单元最多 2 个中文字",
    units3.every((u) => cjkCount(u) <= 2),
    JSON.stringify(units3),
  );
  check(
    "长段落无单元丢失文字",
    units3.join("").replace(/，|。|、/g, "") === para.replace(/，|。|、/g, ""),
    `joined=${units3.join("")}`,
  );
  const en = splitFocusUnits("Hello world, this is a test.");
  check(
    "英文每次一个单词",
    JSON.stringify(en) ===
      JSON.stringify(["Hello", "world,", "this", "is", "a", "test."]),
    JSON.stringify(en),
  );
}

// v4.3 §3：传送带字符窗口按单词边界切分，绝不从单词中间截断。
console.log("snapWordWindow：");
{
  const text = "Hello world, this is a test.";
  // 窗口起在 "world" 中间（第 8 个字符是 'r'）→ 起点退到词首 6。
  const w1 = snapWordWindow(text, 8, 12);
  check("起点退到词首", w1.start === 6, JSON.stringify(w1));
  // 窗口止在 "world" 中间（第 9 个字符是 'l'）→ 终点扩到词尾 11。
  const w2 = snapWordWindow(text, 0, 9);
  check("终点扩到词尾", w2.end === 11, JSON.stringify(w2));
  // 窗口起止都在空格上 → 不动。
  const w3 = snapWordWindow(text, 5, 12);
  check("边界在空格上不动", w3.start === 5 && w3.end === 12, JSON.stringify(w3));
  // 整个单词被窗口盖住 → 不动。
  const w4 = snapWordWindow(text, 6, 11);
  check("整词窗口不动", w4.start === 6 && w4.end === 11, JSON.stringify(w4));
  // 中文按字切（无空格）：起点在字中不退（字即边界）。
  const cn = "马克思主义的基本立场";
  const w5 = snapWordWindow(cn, 3, 7);
  check("中文按字切", w5.start === 3 && w5.end === 7, JSON.stringify(w5));
  // 末尾：窗口止在最后一个词中间 → 扩到词尾（词后句点不算词内字符）。
  const w6 = snapWordWindow(text, 24, 27);
  check("末尾扩到词尾", w6.end === 27, JSON.stringify(w6));
}

// v4.3 §1：相对时间文案。
console.log("formatRecency：");
{
  const now = Math.floor(Date.now() / 1000);
  const today = formatRecency(now);
  check("今天", today.startsWith("今天 "), today);
  const yesterday = formatRecency(now - 86400);
  check("昨天", yesterday.startsWith("昨天 "), yesterday);
  const old = formatRecency(now - 86400 * 5);
  check("更早显示月日", /^\d+月\d+日 \d{2}:\d{2}$/.test(old), old);
}

if (failures > 0) {
  console.log(`\n${failures} 项失败`);
  process.exit(1);
}
console.log("\n全部通过");
