// 朗读（v2 §1.5）：真正实装，用浏览器 speechSynthesis（系统自带免费语音）。
// - 必须在用户手势后启动（播放/朗读按钮点按时调用 speak）。
// - 中英双语音源：自动按文本语言选语音，设置里可手动指定偏好；
//   本机没有对应语音时不静默失败：用默认语音照常出声，并把 warning 交给界面提示。
// - 读完一段由调用方（节拍器）推进下一段；暂停/停止立即静音。

export type TtsLangPref = "auto" | "zh" | "en";
export type TtsLang = "zh" | "en";

export interface SpeakResult {
  ok: boolean;
  /** 本机无对应语言语音、已用默认语音兜底。 */
  fallback: boolean;
  lang: TtsLang;
  reason?: string;
}

export class ReaderTts {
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

  /** 文本含中文字符 → 中文，否则英文。 */
  static detectLang(text: string): TtsLang {
    return /[\u4e00-\u9fff]/.test(text) ? "zh" : "en";
  }

  /** 挑语音：同语言优先，优先本机离线语音（localService），其次任意。 */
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

  /** 朗读一行；上一句未读完先取消。rate 直接取倍速（浏览器会自行夹取）。 */
  speak(
    text: string,
    rate: number,
    onEnd?: () => void,
    onError?: (reason: string) => void,
  ): SpeakResult {
    if (!this.supported) return { ok: false, fallback: false, lang: "zh", reason: "unsupported" };
    if (!this.enabled) return { ok: false, fallback: false, lang: "zh", reason: "disabled" };
    const lang = this.langPref === "auto" ? ReaderTts.detectLang(text) : this.langPref;
    const voice = this.pickVoice(lang);
    try {
      window.speechSynthesis.cancel();
      const u = new SpeechSynthesisUtterance(text);
      u.lang = lang === "zh" ? "zh-CN" : "en-US";
      u.rate = Math.min(3, Math.max(0.5, rate));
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
