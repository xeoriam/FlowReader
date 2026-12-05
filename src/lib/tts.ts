// 朗读：M1 用浏览器 speechSynthesis（系统语音），语速跟随倍速。
// 不支持时优雅降级：调用方改走纯流动阅读，并在界面提示。

export class ReaderTts {
  readonly supported: boolean;
  private enabled = true;
  private voicesLoaded = false;

  constructor() {
    this.supported =
      typeof window !== "undefined" && "speechSynthesis" in window;
    if (this.supported) {
      // 部分平台 voices 是异步加载的，先触发一次加载。
      window.speechSynthesis.getVoices();
      window.speechSynthesis.onvoiceschanged = () => {
        this.voicesLoaded = true;
      };
    }
  }

  /** 挑一个中文语音（有则用，没有就用默认语音）。 */
  private pickVoice(): SpeechSynthesisVoice | null {
    if (!this.supported) return null;
    const voices = window.speechSynthesis.getVoices();
    return (
      voices.find((v) => v.lang.toLowerCase().startsWith("zh")) ?? null
    );
  }

  /** 朗读一行；上一句未读完先取消。rate 直接取倍速（浏览器会自行夹取）。 */
  speak(text: string, rate: number, onEnd?: () => void) {
    if (!this.supported || !this.enabled) return;
    try {
      window.speechSynthesis.cancel();
      const u = new SpeechSynthesisUtterance(text);
      u.lang = "zh-CN";
      u.rate = Math.min(3, Math.max(0.5, rate));
      const voice = this.pickVoice();
      if (voice) u.voice = voice;
      if (onEnd) u.onend = onEnd;
      u.onerror = () => {
        // 朗读失败不抛错：调用方靠节拍继续推进。
      };
      window.speechSynthesis.speak(u);
    } catch {
      // 忽略：降级为纯流动阅读。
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
