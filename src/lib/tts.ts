// 朗读（v3 §1）：内置开源音源，不再只依赖设备系统语音。
//
// 引擎分工（2026-12-05 实测核验过的结论）：
// - 英文：Kokoro-82M（Apache 2.0，kokoro-js + onnx-community/Kokoro-82M-v1.0-ONNX，
//   q8 量化约 86–90MB，首次下载后浏览器缓存，之后离线可用）。
//   注意：kokoro-js 1.2.1 的语音表只含 28 个英文音色、其 phonemizer 只支持英文，
//   所以中文不能走 Kokoro（不是“还没接”，是这个版本根本不支持普通话）。
// - 中文：Piper 华妍 zh_CN-huayan-medium（MIT，rhasspy/piper-voices，约 60MB，
//   IndexedDB 缓存，之后离线可用）。英文备选：Piper Lessac en_US-lessac-medium（MIT，约 60MB）。
// - 兜底：设备系统语音（speechSynthesis）。一旦兜底，界面明确提示“当前为系统语音”，
//   不静默失败、不装作已出声。
// - 音质实话：Kokoro 英文为一档音质；Piper 普通话音质弱一档，仍是目前浏览器端
//   最好的开源免费中文方案；如实告知用户，不夸大。

export type TtsLangPref = "auto" | "zh" | "en";
export type TtsLang = "zh" | "en";
export type TtsEngine = "kokoro" | "piper" | "system";

export interface VoiceOption {
  id: string;
  label: string;
  engine: TtsEngine;
  lang: TtsLang;
  detail: string;
}

/** 设置里可选手的内置开源音色（中文至少 1 个开源音色 + 系统语音；英文 3 个开源音色）。 */
export const VOICE_OPTIONS: VoiceOption[] = [
  { id: "piper-huayan", label: "华妍", engine: "piper", lang: "zh", detail: "中文 · Piper 开源" },
  { id: "kokoro-heart", label: "Heart", engine: "kokoro", lang: "en", detail: "英文 · Kokoro 开源" },
  { id: "kokoro-bella", label: "Bella", engine: "kokoro", lang: "en", detail: "英文 · Kokoro 开源" },
  { id: "piper-lessac", label: "Lessac", engine: "piper", lang: "en", detail: "英文 · Piper 开源" },
];

export const KOKORO_MODEL = "onnx-community/Kokoro-82M-v1.0-ONNX";
export const PIPER_ZH_URL =
  "https://huggingface.co/rhasspy/piper-voices/resolve/main/zh/zh_CN/huayan/medium/zh_CN-huayan-medium.onnx";
export const PIPER_EN_URL =
  "https://huggingface.co/rhasspy/piper-voices/resolve/main/en/en_US/lessac/medium/en_US-lessac-medium.onnx";
/** onnxruntime-web wasm 文件走 jsDelivr（与本地 node_modules 里 1.31.1 同版本）。 */
export const ORT_WASM_CDN = "https://cdn.jsdelivr.net/npm/onnxruntime-web@1.31.1/dist/";
/**
 * v5 包体瘦身：Piper 中文 G2P 的 wasm（约 60MB）不再拷进 static/ 随包分发，
 * 首次需要中文朗读时再从 jsDelivr 下载（版本与 package.json 的 piper-plus 一致）。
 * 下载后由浏览器缓存，之后离线可用；离线且从未下载过时回退系统语音。
 */
export const PIPER_WASM_CDN =
  "https://cdn.jsdelivr.net/npm/piper-plus@0.9.1/dist/rust-wasm/piper_plus_wasm.js";

export interface LoadProgress {
  stage: string;
  label: string;
  loaded: number;
  total: number;
  /** 0–100；无法得知总量时为 null。 */
  pct: number | null;
}

export interface SpeakResult {
  ok: boolean;
  engine: TtsEngine;
  lang: TtsLang;
  /** 本段音频总时长（秒）；系统语音兜底时为 0（无法预知）。 */
  duration: number;
  /** 是否已回退到设备系统语音。 */
  fallback: boolean;
  reason?: string;
}

export interface SpeakCallbacks {
  /** 播放进度（秒）；用于逐字焦点同步。 */
  onTime?: (elapsed: number, duration: number) => void;
  onEnd?: () => void;
  onError?: (reason: string) => void;
}

/** 音频诊断行（v4 §2）：常驻朗读区，实时说明当前状态与最近一次错误。 */
export interface TtsDiagnostics {
  /** 当前实际发声引擎：Piper / Kokoro / 系统语音 / 未开始。 */
  engine: string;
  /** 模型状态：已下载 / 下载中 x% / 未下载。 */
  modelState: string;
  /** 音频上下文：已就绪 / 被浏览器暂停 / 未创建。 */
  audioState: string;
  /** 最近一次错误的中文原因；无错误时为 null。 */
  lastError: string | null;
}

const TRIAL_TEXT: Record<TtsLang, string> = {
  zh: "你好，这是 FlowReader 的朗读试听。",
  en: "Hello, this is a FlowReader voice preview.",
};

/** 把技术错误翻译成人话原因（诊断行展示）。 */
export function humanTtsReason(e: unknown): string {
  const msg = e instanceof Error ? e.message : String(e ?? "");
  if (/failed to fetch|networkerror|network error|load failed/i.test(msg)) {
    return "网络连接失败，模型下载不到（请检查网络后重试）";
  }
  if (/404|not found/i.test(msg)) return "模型文件未找到（可能已被移动）";
  if (/quota|storage/i.test(msg)) return "浏览器存储空间不足，模型缓存失败";
  if (/wasm|webassembly/i.test(msg)) return "浏览器不支持 WebAssembly 推理";
  if (msg) return `内置音源加载失败：${msg.slice(0, 60)}`;
  return "内置音源加载失败（未知原因）";
}

const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v));

/** 文本含中文字符 → 中文，否则英文。 */
export function detectLang(text: string): TtsLang {
  return /[\u4e00-\u9fff]/.test(text) ? "zh" : "en";
}

/** Kokoro 单次生成有 510 token 上限：按句末切成 ≤350 字的块再拼。 */
function splitSpeakChunks(text: string, maxChars = 350): string[] {
  const parts = text.split(/(?<=[。！？；.!?;\n])/);
  const chunks: string[] = [];
  let cur = "";
  for (const p of parts) {
    const t = p.trim();
    if (!t) continue;
    if (cur && cur.length + t.length > maxChars) {
      chunks.push(cur);
      cur = t;
    } else {
      cur = cur ? cur + t : t;
    }
  }
  if (cur) chunks.push(cur);
  return chunks.length > 0 ? chunks : [text];
}

// ---------------------------------------------------------------------------
// 系统语音兜底（v2 的 ReaderTts 原样保留，只改名）。
// ---------------------------------------------------------------------------

export class SystemTts {
  readonly supported: boolean;
  langPref: TtsLangPref = "auto";
  private enabled = true;
  private voices: SpeechSynthesisVoice[] = [];
  private onVoices: (() => void) | null = null;

  constructor(onVoicesChanged?: () => void) {
    this.supported =
      typeof window !== "undefined" && "speechSynthesis" in window;
    if (this.supported) {
      this.onVoices = onVoicesChanged ?? null;
      this.refreshVoices();
      window.speechSynthesis.onvoiceschanged = () => {
        this.refreshVoices();
        this.onVoices?.();
      };
    }
  }

  refreshVoices() {
    if (!this.supported) return;
    try {
      this.voices = window.speechSynthesis.getVoices();
    } catch {
      this.voices = [];
    }
  }

  get voiceCount() {
    return this.voices.length;
  }

  hasVoice(lang: TtsLang): boolean {
    return this.voices.some((v) =>
      v.lang.toLowerCase().startsWith(lang === "zh" ? "zh" : "en"),
    );
  }

  private pickVoice(lang: TtsLang): SpeechSynthesisVoice | null {
    const prefix = lang === "zh" ? "zh" : "en";
    const same = this.voices.filter((v) =>
      v.lang.toLowerCase().startsWith(prefix),
    );
    return (
      same.find((v) => v.localService) ??
      same.find((v) => v.lang.toLowerCase() === (lang === "zh" ? "zh-cn" : "en-us")) ??
      same[0] ??
      null
    );
  }

  speak(
    text: string,
    rate: number,
    onEnd?: () => void,
    onError?: (reason: string) => void,
  ): { ok: boolean; fallback: boolean; lang: TtsLang; reason?: string } {
    if (!this.supported) return { ok: false, fallback: false, lang: "zh", reason: "unsupported" };
    if (!this.enabled) return { ok: false, fallback: false, lang: "zh", reason: "disabled" };
    const lang = this.langPref === "auto" ? detectLang(text) : this.langPref;
    const voice = this.pickVoice(lang);
    try {
      window.speechSynthesis.cancel();
      const u = new SpeechSynthesisUtterance(text);
      u.lang = lang === "zh" ? "zh-CN" : "en-US";
      u.rate = clamp(rate, 0.5, 3);
      if (voice) u.voice = voice;
      if (onEnd) u.onend = onEnd;
      u.onerror = (e) => {
        onError?.(e.error || "unknown");
      };
      window.speechSynthesis.speak(u);
      return { ok: true, fallback: !voice, lang };
    } catch {
      onError?.("exception");
      return { ok: false, fallback: false, lang, reason: "exception" };
    }
  }

  stop() {
    if (!this.supported) return;
    try {
      window.speechSynthesis.cancel();
    } catch {
      /* ignore */
    }
  }

  setEnabled(v: boolean) {
    this.enabled = v;
    if (!v) this.stop();
  }
}

// ---------------------------------------------------------------------------
// 内置开源音源主入口：Kokoro（英文）+ Piper（中文/英文备选）+ 系统兜底。
// ---------------------------------------------------------------------------

type KokoroInstance = {
  generate: (
    text: string,
    opts?: { voice?: string; speed?: number },
  ) => Promise<{ data: Float32Array; sampling_rate: number }>;
};

type PiperInstance = {
  synthesize: (
    text: string,
    opts?: { language?: string; lengthScale?: number },
  ) => Promise<{ samples: Float32Array; sampleRate: number; duration: number }>;
  dispose?: () => void;
};

export class VoiceTts {
  langPref: TtsLangPref = "auto";
  /** 每语言的偏好音色 id（见 VOICE_OPTIONS）。 */
  voicePref: Record<TtsLang, string> = {
    zh: "piper-huayan",
    en: "kokoro-heart",
  };
  /** 模型下载进度回调；加载完成/失败时传 null。 */
  onLoadProgress: ((p: LoadProgress | null) => void) | null = null;
  /** 当前是否处于系统语音兜底（界面据此提示“当前为系统语音”）。 */
  usingSystemFallback = false;
  /** 引擎切换回调（内置 ↔ 系统兜底），界面据此实时更新提示。 */
  onEngineChange: ((usingSystem: boolean) => void) | null = null;
  /** 诊断行回调（v4 §2）：引擎/模型/音频状态/最近错误变化时触发。 */
  onDiagnostics: ((d: TtsDiagnostics) => void) | null = null;
  /** 最近一次错误的中文原因；无错误时为 null。 */
  lastError: string | null = null;
  /** 最近一次实际发声的引擎标签。 */
  private lastEngineLabel = "未开始";
  private lastProgress: LoadProgress | null = null;

  private enabled = true;
  private system = new SystemTts();
  private kokoro: KokoroInstance | null = null;
  private kokoroLoading: Promise<KokoroInstance> | null = null;
  private piperZh: PiperInstance | null = null;
  private piperZhLoading: Promise<PiperInstance> | null = null;
  private piperEn: PiperInstance | null = null;
  private piperEnLoading: Promise<PiperInstance> | null = null;

  private audioCtx: AudioContext | null = null;
  private currentSource: AudioBufferSourceNode | null = null;
  private timeTimer: ReturnType<typeof setInterval> | null = null;
  private speakToken = 0;
  /** 当前 speak() 的 resolve；stop() 用它立刻结束等待。 */
  private pendingResolve: ((r: SpeakResult) => void) | null = null;

  get supported(): boolean {
    return true; // 内置引擎走 WebAudio + fetch；系统语音只是兜底。
  }

  get hasSystemVoice(): boolean {
    return this.system.supported;
  }

  hasSystemVoiceFor(lang: TtsLang): boolean {
    return this.system.hasVoice(lang);
  }

  private emitProgress(p: LoadProgress | null) {
    this.lastProgress = p;
    try {
      this.onLoadProgress?.(p);
    } catch {
      /* 忽略 */
    }
    this.emitDiagnostics();
  }

  /** 当前诊断快照（诊断行展示）。 */
  getDiagnostics(): TtsDiagnostics {
    let modelState = "未下载";
    if (this.kokoro || this.piperZh || this.piperEn) modelState = "已下载";
    else if (this.lastProgress) {
      modelState =
        this.lastProgress.pct !== null
          ? `下载中 ${this.lastProgress.pct}%`
          : "下载中…";
    }
    const audioState = !this.audioCtx
      ? "未创建"
      : this.audioCtx.state === "running"
        ? "已就绪"
        : "被浏览器暂停";
    return {
      engine: this.lastEngineLabel,
      modelState,
      audioState,
      lastError: this.lastError,
    };
  }

  private emitDiagnostics() {
    try {
      this.onDiagnostics?.(this.getDiagnostics());
    } catch {
      /* 忽略 */
    }
  }

  private ensureAudioContext(): AudioContext | null {
    try {
      if (!this.audioCtx) {
        const AC =
          window.AudioContext ??
          (window as unknown as { webkitAudioContext?: typeof AudioContext })
            .webkitAudioContext;
        if (!AC) return null;
        this.audioCtx = new AC();
      }
      if (this.audioCtx.state === "suspended") void this.audioCtx.resume();
      return this.audioCtx;
    } catch {
      return null;
    }
  }

  /**
   * v4 关键修复：创建 AudioContext 后**等待**它真正进入 running 再返回。
   * 旧代码 resume() 是 fire-and-forget，声源在 suspended 状态下 start，
   * 导致“生成成功、播放无声”——这是连续三版听不到声音的最可能原因。
   * 必须在用户点按手势中调用（speak/trial 的入口正是手势）。
   */
  private async wakeAudio(): Promise<AudioContext | null> {
    try {
      const ctx = this.ensureAudioContext();
      if (!ctx) return null;
      if (ctx.state === "suspended") {
        try {
          await ctx.resume();
        } catch {
          /* 仍 suspended */
        }
      }
      this.emitDiagnostics();
      return ctx.state === "running" ? ctx : null;
    } catch {
      return null;
    }
  }

  /** 试听指定音色（v4 §2）：点一下立即播放一句短样例，验证有没有声。 */
  async trial(
    voiceId: string,
  ): Promise<{ ok: boolean; engine: TtsEngine; reason?: string }> {
    const opt = VOICE_OPTIONS.find((v) => v.id === voiceId);
    if (!opt) return { ok: false, engine: "system", reason: "未知音色" };
    this.stop();
    const saved = this.voicePref[opt.lang];
    this.voicePref[opt.lang] = voiceId;
    const res = await this.speak(TRIAL_TEXT[opt.lang], 1, {});
    this.voicePref[opt.lang] = saved;
    return { ok: res.ok, engine: res.engine, reason: res.reason };
  }

  private async loadKokoro(): Promise<KokoroInstance> {
    if (this.kokoro) return this.kokoro;
    if (!this.kokoroLoading) {
      this.kokoroLoading = (async () => {
        const { KokoroTTS, env } = await import("kokoro-js");
        try {
          env.wasmPaths = ORT_WASM_CDN;
        } catch {
          /* 旧版 transformers 没有该设置时忽略 */
        }
        const inst = await KokoroTTS.from_pretrained(KOKORO_MODEL, {
          dtype: "q8",
          device: "wasm",
          progress_callback: (p: {
            status: string;
            file?: string;
            name?: string;
            progress?: number;
            loaded?: number;
            total?: number;
          }) => {
            if (p.status === "progress" || p.status === "initiate") {
              this.emitProgress({
                stage: "kokoro",
                label: `正在下载英文语音模型（约 90MB，仅第一次）· ${p.file ?? p.name ?? ""}`,
                loaded: p.loaded ?? 0,
                total: p.total ?? 0,
                pct:
                  typeof p.progress === "number"
                    ? Math.round(p.progress * 100)
                    : null,
              });
            }
          },
        });
        this.kokoro = inst as unknown as KokoroInstance;
        this.emitProgress(null);
        return this.kokoro;
      })().catch((e) => {
        this.kokoroLoading = null;
        this.emitProgress(null);
        throw e;
      });
    }
    return this.kokoroLoading;
  }

  private async loadPiper(lang: TtsLang): Promise<PiperInstance> {
    const url = lang === "zh" ? PIPER_ZH_URL : PIPER_EN_URL;
    const cached = lang === "zh" ? this.piperZh : this.piperEn;
    if (cached) return cached;
    const loading = lang === "zh" ? this.piperZhLoading : this.piperEnLoading;
    if (loading) return loading;
    const p = (async () => {
      const [{ PiperPlus }, ort] = await Promise.all([
        import("piper-plus"),
        import("onnxruntime-web"),
      ]);
      try {
        (ort as { env: { wasm: { wasmPaths: string } } }).env.wasm.wasmPaths =
          ORT_WASM_CDN;
      } catch {
        /* 忽略 */
      }
      const label = lang === "zh" ? "中文语音模型华妍（约 60MB，仅第一次）" : "英文语音模型 Lessac（约 60MB，仅第一次）";
      this.emitProgress({ stage: "piper", label: `正在下载${label}`, loaded: 0, total: 0, pct: 0 });
      const inst = await PiperPlus.initialize({
        model: url,
        ort,
        wasmG2pUrl: PIPER_WASM_CDN,
        onProgress: (info: { stage: string; progress: number; message: string }) => {
          this.emitProgress({
            stage: "piper",
            label: info.message || `正在下载${label}`,
            loaded: 0,
            total: 0,
            pct: Math.round(clamp(info.progress, 0, 1) * 100),
          });
        },
      });
      this.emitProgress(null);
      if (lang === "zh") this.piperZh = inst as unknown as PiperInstance;
      else this.piperEn = inst as unknown as PiperInstance;
      return inst as unknown as PiperInstance;
    })().catch((e) => {
      if (lang === "zh") this.piperZhLoading = null;
      else this.piperEnLoading = null;
      this.emitProgress(null);
      throw e;
    });
    if (lang === "zh") this.piperZhLoading = p;
    else this.piperEnLoading = p;
    return p;
  }

  /** 生成一段文本的音频采样（内置引擎）；失败抛错，由 speak() 兜底。 */
  private async generateBuiltIn(
    text: string,
    rate: number,
    engine: TtsEngine,
    lang: TtsLang,
    voiceId: string,
  ): Promise<{ samples: Float32Array; sampleRate: number; duration: number }> {
    if (engine === "kokoro") {
      const kokoro = await this.loadKokoro();
      const kokoroVoice = voiceId === "kokoro-bella" ? "af_bella" : "af_heart";
      const chunks = splitSpeakChunks(text);
      const parts: Float32Array[] = [];
      let total = 0;
      for (const chunk of chunks) {
        const audio = await kokoro.generate(chunk, {
          voice: kokoroVoice,
          speed: clamp(rate, 0.5, 2),
        });
        parts.push(audio.data);
        total += audio.data.length;
      }
      const merged = new Float32Array(total);
      let off = 0;
      for (const part of parts) {
        merged.set(part, off);
        off += part.length;
      }
      return { samples: merged, sampleRate: 24000, duration: total / 24000 };
    }
    // piper
    const piper = await this.loadPiper(lang);
    const res = await piper.synthesize(text, {
      language: lang,
      lengthScale: clamp(1 / rate, 0.4, 2),
    });
    return { samples: res.samples, sampleRate: res.sampleRate, duration: res.duration };
  }

  /** 用 AudioContext 播放采样；返回总时长。onTime 用于逐字焦点同步。
   * 调用前必须已 await wakeAudio()；若上下文仍未 running，拒绝播放并报错，
   * 绝不在 suspended 状态下 start（否则无声且 onended 永不触发）。 */
  private playSamples(
    samples: Float32Array,
    sampleRate: number,
    cb: SpeakCallbacks,
    token: number,
  ): number {
    const ctx = this.audioCtx;
    const duration = samples.length / sampleRate;
    if (!ctx || ctx.state !== "running") {
      cb.onError?.("audio-suspended");
      return duration;
    }
    this.stopCurrentSource();
    const buf = ctx.createBuffer(1, samples.length, sampleRate);
    buf.copyToChannel(samples as Float32Array<ArrayBuffer>, 0);
    const src = ctx.createBufferSource();
    src.buffer = buf;
    src.connect(ctx.destination);
    this.currentSource = src;
    const startAt = ctx.currentTime + 0.02;
    src.onended = () => {
      if (token !== this.speakToken) return;
      this.clearTimeTimer();
      cb.onEnd?.();
    };
    src.start(startAt);
    this.clearTimeTimer();
    this.timeTimer = setInterval(() => {
      if (token !== this.speakToken) return;
      const elapsed = clamp(ctx.currentTime - startAt, 0, duration);
      cb.onTime?.(elapsed, duration);
      if (elapsed >= duration) this.clearTimeTimer();
    }, 80);
    return duration;
  }

  private stopCurrentSource() {
    if (this.currentSource) {
      try {
        this.currentSource.onended = null;
        this.currentSource.stop();
      } catch {
        /* 已停 */
      }
      this.currentSource = null;
    }
    this.clearTimeTimer();
  }

  private clearTimeTimer() {
    if (this.timeTimer) {
      clearInterval(this.timeTimer);
      this.timeTimer = null;
    }
  }

  /** 朗读一段文本。优先内置开源音源；加载/生成失败时回退系统语音并明确标记。
   * 返回的 Promise 在音频播完（或彻底失败）时才 resolve，便于调用方按音频推进；
   * stop() 会立刻以“已停止” resolve，避免调用方一直等。 */
  async speak(
    text: string,
    rate: number,
    cb: SpeakCallbacks = {},
  ): Promise<SpeakResult> {
    const token = ++this.speakToken;
    this.stopCurrentSource();
    this.system.stop();
    this.lastError = null;
    if (!this.enabled) return { ok: false, engine: "system", lang: "zh", duration: 0, fallback: false, reason: "disabled" };
    const clean = text.trim();
    if (!clean) return { ok: false, engine: "system", lang: "zh", duration: 0, fallback: false, reason: "empty" };
    const lang = this.langPref === "auto" ? detectLang(clean) : this.langPref;
    const voiceId = this.voicePref[lang];
    const opt = VOICE_OPTIONS.find((v) => v.id === voiceId);
    const engine: TtsEngine = opt?.engine ?? (lang === "zh" ? "piper" : "kokoro");
    // 用户在设置里明确选了“系统语音”：直接走系统通道（不是失败兜底）。
    if (voiceId === "system" || engine === "system") {
      this.usingSystemFallback = false;
      this.lastEngineLabel = "系统语音";
      this.emitDiagnostics();
      return this.speakViaSystem(clean, rate, lang, cb, token, false);
    }
    // v4：先唤醒音频上下文（手势内 await resume）。唤不醒则不硬播内置音频，
    // 直接走系统语音兜底并记录原因——绝不静默无声。
    const awake = await this.wakeAudio();
    if (!awake) {
      this.lastError = "音频上下文被浏览器暂停：请点按页面后重试";
      this.lastEngineLabel = "系统语音";
      this.usingSystemFallback = true;
      this.onEngineChange?.(true);
      this.emitDiagnostics();
      return this.speakViaSystem(clean, rate, lang, cb, token, true);
    }
    try {
      const { samples, sampleRate, duration } = await this.generateBuiltIn(
        clean,
        rate,
        engine,
        lang,
        voiceId,
      );
      if (token !== this.speakToken) {
        return { ok: false, engine, lang, duration, fallback: false, reason: "superseded" };
      }
      this.usingSystemFallback = false;
      this.lastEngineLabel = engine === "kokoro" ? "Kokoro" : "Piper";
      this.onEngineChange?.(false);
      this.emitDiagnostics();
      return await new Promise<SpeakResult>((resolve) => {
        this.pendingResolve = resolve;
        this.playSamples(samples, sampleRate, {
          onTime: cb.onTime,
          onEnd: () => {
            this.pendingResolve = null;
            resolve({ ok: true, engine, lang, duration, fallback: false });
          },
          onError: () => {
            this.pendingResolve = null;
            resolve({ ok: false, engine, lang, duration, fallback: false, reason: "play-error" });
          },
        }, token);
      });
    } catch (e) {
      // 内置引擎失败 → 系统语音兜底（不静默失败：标记 + 提示由界面展示）。
      this.lastError = humanTtsReason(e);
      this.lastEngineLabel = "系统语音";
      this.usingSystemFallback = true;
      this.onEngineChange?.(true);
      this.emitDiagnostics();
      return this.speakViaSystem(clean, rate, lang, cb, token, true);
    }
  }

  /** 系统语音通道：以 Promise 等音频播完；stop() 可提前 resolve。 */
  private speakViaSystem(
    text: string,
    rate: number,
    lang: TtsLang,
    cb: SpeakCallbacks,
    token: number,
    isFallback: boolean,
  ): Promise<SpeakResult> {
    return new Promise<SpeakResult>((resolve) => {
      let done = false;
      const finish = (r: SpeakResult) => {
        if (done) return;
        done = true;
        this.pendingResolve = null;
        resolve(r);
      };
      this.pendingResolve = (r: SpeakResult) => finish(r);
      const estSecs = Math.max(1, (text.length / (220 * Math.max(0.5, rate))) * 60);
      const watchdog = setTimeout(() => {
        finish({ ok: true, engine: "system", lang, duration: 0, fallback: isFallback, reason: "watchdog" });
      }, (estSecs + 12) * 1000);
      const res = this.system.speak(
        text,
        rate,
        () => {
          clearTimeout(watchdog);
          if (token !== this.speakToken) {
            finish({ ok: false, engine: "system", lang, duration: 0, fallback: isFallback, reason: "stopped" });
            return;
          }
          cb.onEnd?.();
          finish({ ok: true, engine: "system", lang, duration: 0, fallback: isFallback });
        },
        (reason) => {
          clearTimeout(watchdog);
          cb.onError?.(reason);
          finish({ ok: false, engine: "system", lang, duration: 0, fallback: isFallback, reason });
        },
      );
      if (!res.ok) {
        clearTimeout(watchdog);
        finish({ ok: false, engine: "system", lang: res.lang, duration: 0, fallback: isFallback, reason: res.reason });
      }
    });
  }

  stop() {
    this.speakToken++;
    this.stopCurrentSource();
    this.system.stop();
    if (this.pendingResolve) {
      const resolve = this.pendingResolve;
      this.pendingResolve = null;
      resolve({ ok: false, engine: "system", lang: "zh", duration: 0, fallback: false, reason: "stopped" });
    }
  }

  setEnabled(v: boolean) {
    this.enabled = v;
    if (!v) this.stop();
  }
}
