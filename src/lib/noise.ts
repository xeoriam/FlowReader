// 白噪音：M1 用 Web Audio API 程序化生成（不依赖原生音频库；
// M2 再换 rodio 做原生混音时，接口保持不变）。
// 雨声 = 白噪音过低通滤波（约 1000Hz），听感柔和；白噪音 = 不滤波。

export type NoiseKind = "rain" | "white";

export class NoisePlayer {
  private ctx: AudioContext | null = null;
  private gain: GainNode | null = null;
  private source: AudioBufferSourceNode | null = null;
  private filter: BiquadFilterNode | null = null;
  private kind: NoiseKind = "rain";
  private volume = 0.15;
  private running = false;

  get isRunning() {
    return this.running;
  }

  private ensureContext() {
    if (!this.ctx) {
      const AC =
        window.AudioContext ??
        (window as unknown as { webkitAudioContext?: typeof AudioContext })
          .webkitAudioContext;
      if (!AC) throw new Error("当前环境不支持 Web Audio");
      this.ctx = new AC();
    }
    if (this.ctx.state === "suspended") void this.ctx.resume();
    return this.ctx;
  }

  private makeNoiseBuffer(ctx: AudioContext): AudioBuffer {
    const len = ctx.sampleRate * 2; // 2 秒循环
    const buffer = ctx.createBuffer(1, len, ctx.sampleRate);
    const data = buffer.getChannelData(0);
    for (let i = 0; i < len; i++) data[i] = Math.random() * 2 - 1;
    return buffer;
  }

  start(kind: NoiseKind = this.kind) {
    this.kind = kind;
    try {
      const ctx = this.ensureContext();
      this.stop();
      this.source = ctx.createBufferSource();
      this.source.buffer = this.makeNoiseBuffer(ctx);
      this.source.loop = true;
      this.filter = ctx.createBiquadFilter();
      this.filter.type = "lowpass";
      // 雨声低通约 1000Hz；白噪音放宽到 8000Hz（接近全频段）。
      this.filter.frequency.value = kind === "rain" ? 1000 : 8000;
      this.gain = ctx.createGain();
      this.gain.gain.value = this.volume;
      this.source.connect(this.filter);
      this.filter.connect(this.gain);
      this.gain.connect(ctx.destination);
      this.source.start();
      this.running = true;
    } catch {
      // Web Audio 不可用时静默失败：不影响阅读主流程。
      this.running = false;
    }
  }

  setVolume(v: number) {
    this.volume = Math.min(1, Math.max(0, v));
    if (this.gain && this.ctx) {
      this.gain.gain.setTargetAtTime(this.volume, this.ctx.currentTime, 0.1);
    }
  }

  stop() {
    try {
      this.source?.stop();
    } catch {
      /* 已停止 */
    }
    this.source?.disconnect();
    this.filter?.disconnect();
    this.gain?.disconnect();
    this.source = null;
    this.filter = null;
    this.gain = null;
    this.running = false;
  }
}
