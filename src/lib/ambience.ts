// 氛围音库（v4 §1）：真实录音为主 + 噪声类合成。
//
// 录音：SpritePilot 环境音组 12 首，CC0 1.0（公共领域），见 static/sounds/SOURCES.md。
//   全部下载进项目 static/sounds/（MP3，各 13.2 秒无缝循环），播放用双声源
//   交叉淡化循环消除 MP3 接缝；首次加载后进 Cache Storage，离线可用。
// 合成：白/粉/棕噪音（噪声本身无版权问题）+ 咖啡馆/雷雨（暂无合适 CC0 单首，
//   保留合成并在界面标注“合成”，不虚构来源）。
// 朗读走 tts.ts，不走这条通道。

import type { AmbienceState } from "./types";

export type AmbienceId =
  | "rain"
  | "wind"
  | "ocean"
  | "fire"
  | "forest"
  | "river"
  | "cave"
  | "night"
  | "desert"
  | "city"
  | "dungeon"
  | "roof"
  | "white"
  | "pink"
  | "brown"
  | "cafe"
  | "storm";

export type AmbienceKind = "recording" | "synth";

export interface AmbienceDef {
  id: AmbienceId;
  label: string;
  hint: string;
  kind: AmbienceKind;
  /** 真实录音的文件名（位于 static/sounds/）。 */
  file?: string;
}

export const AMBIENCE_DEFS: AmbienceDef[] = [
  { id: "rain", label: "雨声", hint: "真实录音 · CC0", kind: "recording", file: "rain.mp3" },
  { id: "wind", label: "风声", hint: "真实录音 · CC0", kind: "recording", file: "wind.mp3" },
  { id: "ocean", label: "海浪", hint: "真实录音 · CC0", kind: "recording", file: "ocean.mp3" },
  { id: "fire", label: "篝火", hint: "真实录音 · CC0", kind: "recording", file: "campfire.mp3" },
  { id: "forest", label: "森林", hint: "真实录音 · CC0", kind: "recording", file: "forest.mp3" },
  { id: "river", label: "溪流", hint: "真实录音 · CC0", kind: "recording", file: "river.mp3" },
  { id: "cave", label: "洞穴", hint: "真实录音 · CC0", kind: "recording", file: "cave.mp3" },
  { id: "night", label: "夏夜", hint: "蟋蟀 · 真实录音 · CC0", kind: "recording", file: "night.mp3" },
  { id: "desert", label: "沙漠风", hint: "真实录音 · CC0", kind: "recording", file: "desert-wind.mp3" },
  { id: "city", label: "城市夜", hint: "真实录音 · CC0", kind: "recording", file: "city-night.mp3" },
  { id: "dungeon", label: "地牢", hint: "真实录音 · CC0", kind: "recording", file: "dungeon.mp3" },
  { id: "roof", label: "屋檐雨", hint: "真实录音 · CC0", kind: "recording", file: "rain-roof.mp3" },
  { id: "white", label: "白噪音", hint: "合成噪声", kind: "synth" },
  { id: "pink", label: "粉红噪音", hint: "合成噪声", kind: "synth" },
  { id: "brown", label: "棕噪音", hint: "合成噪声", kind: "synth" },
  { id: "cafe", label: "咖啡馆", hint: "合成（暂无 CC0 单首）", kind: "synth" },
  { id: "storm", label: "雷雨", hint: "合成（暂无 CC0 单首）", kind: "synth" },
];

export const AMBIENCE_DEF_MAP: Record<AmbienceId, AmbienceDef> = Object.fromEntries(
  AMBIENCE_DEFS.map((d) => [d.id, d]),
) as Record<AmbienceId, AmbienceDef>;

export const DEFAULT_AMBIENCE_VOL = 0.15;

/** 录音缓存：Cache Storage 键（离线可用）。 */
const SOUND_CACHE = "flowreader-sounds-v1";

interface Chain {
  stop: () => void;
  gain: GainNode;
}

export class AmbienceMixer {
  private ctx: AudioContext | null = null;
  private master: GainNode | null = null;
  private buffers: Record<"white" | "pink" | "brown", AudioBuffer> | null = null;
  private recordingBuffers = new Map<AmbienceId, AudioBuffer>();
  private recordingLoading = new Map<AmbienceId, Promise<AudioBuffer | null>>();
  private chains = new Map<AmbienceId, Chain>();
  private volumes = new Map<AmbienceId, number>();
  private mutedFlag = false;

  get activeIds(): AmbienceId[] {
    return [...this.chains.keys()];
  }

  get muted() {
    return this.mutedFlag;
  }

  isActive(id: AmbienceId) {
    return this.chains.has(id);
  }

  volumeOf(id: AmbienceId) {
    return this.volumes.get(id) ?? DEFAULT_AMBIENCE_VOL;
  }

  /** 创建 AudioContext 并等待它真正进入 running（v4：不再 fire-and-forget resume）。 */
  private async wake(): Promise<AudioContext | null> {
    try {
      if (!this.ctx) {
        const AC =
          window.AudioContext ??
          (window as unknown as { webkitAudioContext?: typeof AudioContext })
            .webkitAudioContext;
        if (!AC) return null;
        this.ctx = new AC();
        this.master = this.ctx.createGain();
        this.master.gain.value = this.mutedFlag ? 0 : 1;
        this.master.connect(this.ctx.destination);
        this.buffers = {
          white: this.makeWhiteBuffer(),
          pink: this.makePinkBuffer(),
          brown: this.makeBrownBuffer(),
        };
      }
      if (this.ctx.state === "suspended") {
        try {
          await this.ctx.resume();
        } catch {
          /* 仍 suspended：调用方据此判断 */
        }
      }
      return this.ctx;
    } catch {
      return null;
    }
  }

  /** 当前音频上下文状态（诊断用）。 */
  get audioState(): string {
    if (!this.ctx) return "未创建";
    return this.ctx.state === "running" ? "已就绪" : "被浏览器暂停";
  }

  private makeWhiteBuffer(): AudioBuffer {
    const ctx = this.ctx!;
    const len = ctx.sampleRate * 2;
    const buf = ctx.createBuffer(1, len, ctx.sampleRate);
    const d = buf.getChannelData(0);
    for (let i = 0; i < len; i++) d[i] = Math.random() * 2 - 1;
    return buf;
  }

  /** Paul Kellet 近似粉红噪音。 */
  private makePinkBuffer(): AudioBuffer {
    const ctx = this.ctx!;
    const len = ctx.sampleRate * 2;
    const buf = ctx.createBuffer(1, len, ctx.sampleRate);
    const d = buf.getChannelData(0);
    let b0 = 0, b1 = 0, b2 = 0, b3 = 0, b4 = 0, b5 = 0, b6 = 0;
    for (let i = 0; i < len; i++) {
      const white = Math.random() * 2 - 1;
      b0 = 0.99886 * b0 + white * 0.0555179;
      b1 = 0.99332 * b1 + white * 0.0750759;
      b2 = 0.969 * b2 + white * 0.153852;
      b3 = 0.8665 * b3 + white * 0.3104856;
      b4 = 0.55 * b4 + white * 0.5329522;
      b5 = -0.7616 * b5 - white * 0.016898;
      const pink = b0 + b1 + b2 + b3 + b4 + b5 + b6 + white * 0.5362;
      b6 = white * 0.115926;
      d[i] = pink * 0.11;
    }
    return buf;
  }

  /** 棕噪音：白噪音积分 + 泄漏，低频为主。 */
  private makeBrownBuffer(): AudioBuffer {
    const ctx = this.ctx!;
    const len = ctx.sampleRate * 2;
    const buf = ctx.createBuffer(1, len, ctx.sampleRate);
    const d = buf.getChannelData(0);
    let last = 0;
    for (let i = 0; i < len; i++) {
      const white = Math.random() * 2 - 1;
      last = (last + 0.02 * white) / 1.02;
      d[i] = last * 3.5;
    }
    return buf;
  }

  private loopSource(buffer: AudioBuffer): AudioBufferSourceNode {
    const src = this.ctx!.createBufferSource();
    src.buffer = buffer;
    src.loop = true;
    return src;
  }

  private filter(type: BiquadFilterType, freq: number, q = 1): BiquadFilterNode {
    const f = this.ctx!.createBiquadFilter();
    f.type = type;
    f.frequency.value = freq;
    f.Q.value = q;
    return f;
  }

  // ---------- 真实录音：Cache Storage 优先，解码后交叉淡化循环 ----------

  private soundUrl(id: AmbienceId): string {
    const def = AMBIENCE_DEF_MAP[id];
    return `${import.meta.env.BASE_URL}sounds/${def.file ?? `${id}.mp3`}`;
  }

  /** 取一首录音的解码 buffer（Cache Storage 命中则离线可用；失败返回 null）。 */
  private loadRecording(id: AmbienceId): Promise<AudioBuffer | null> {
    const cached = this.recordingBuffers.get(id);
    if (cached) return Promise.resolve(cached);
    const loading = this.recordingLoading.get(id);
    if (loading) return loading;
    const p = (async (): Promise<AudioBuffer | null> => {
      try {
        const url = this.soundUrl(id);
        let resp: Response | undefined;
        try {
          const cache = await caches.open(SOUND_CACHE);
          const hit = await cache.match(url);
          if (hit) {
            resp = hit;
          } else {
            const net = await fetch(url);
            if (!net.ok) return null;
            try {
              await cache.put(url, net.clone());
            } catch {
              /* 缓存失败不影响播放 */
            }
            resp = net;
          }
        } catch {
          resp = await fetch(url);
          if (!resp.ok) return null;
        }
        const data = await resp.arrayBuffer();
        const buf = await this.ctx!.decodeAudioData(data);
        this.recordingBuffers.set(id, buf);
        return buf;
      } catch {
        return null;
      }
    })();
    this.recordingLoading.set(id, p);
    p.then((buf) => {
      if (!buf) this.recordingLoading.delete(id);
    });
    return p;
  }

  /**
   * 双声源交叉淡化循环：每 (时长 - 淡入) 启动一个新声源，前一声源在淡入时间内
   * 渐出后停止，消除 MP3 编码填充造成的接缝“咔哒”声。
   */
  private startRecordingLoop(
    buffer: AudioBuffer,
    gain: GainNode,
  ): () => void {
    const ctx = this.ctx!;
    const dur = buffer.duration;
    const fade = Math.min(1.5, dur / 4);
    let current: { src: AudioBufferSourceNode; g: GainNode } | null = null;
    let stopped = false;
    const spawn = (when: number, from: number, to: number) => {
      const src = ctx.createBufferSource();
      src.buffer = buffer;
      const g = ctx.createGain();
      g.gain.setValueAtTime(from, when);
      if (to !== from) g.gain.linearRampToValueAtTime(to, when + fade);
      src.connect(g);
      g.connect(gain);
      src.start(when);
      return { src, g };
    };
    current = spawn(ctx.currentTime + 0.05, 1, 1);
    const timer = setInterval(() => {
      if (stopped || !current) return;
      const now = ctx.currentTime + 0.05;
      const prev = current;
      current = spawn(now, 0, 1);
      prev.g.gain.setTargetAtTime(0, now, fade / 3);
      const oldSrc = prev.src;
      const oldG = prev.g;
      setTimeout(() => {
        try {
          oldSrc.stop();
        } catch {
          /* 已停 */
        }
        oldSrc.disconnect();
        oldG.disconnect();
      }, (fade + 0.3) * 1000);
    }, Math.max(1000, (dur - fade) * 1000));
    return () => {
      stopped = true;
      clearInterval(timer);
      if (current) {
        try {
          current.src.stop();
        } catch {
          /* 已停 */
        }
        current.src.disconnect();
        current.g.disconnect();
        current = null;
      }
    };
  }

  // ---------- 合成声音链（噪声类 + 咖啡馆/雷雨） ----------

  /** 造一条合成声音链并接入总线；返回停用函数。 */
  private buildSynthChain(id: AmbienceId, gain: GainNode): Chain {
    const ctx = this.ctx!;
    const timers: ReturnType<typeof setInterval>[] = [];
    const oscs: OscillatorNode[] = [];
    const stopExtra = () => {
      timers.forEach(clearInterval);
      oscs.forEach((o) => {
        try {
          o.stop();
        } catch {
          /* 已停 */
        }
      });
    };
    const noise = this.buffers!;
    switch (id) {
      case "white": {
        const src = this.loopSource(noise.white);
        src.connect(gain);
        src.start();
        return { stop: () => { try { src.stop(); } catch { /* ignore */ } src.disconnect(); }, gain };
      }
      case "pink": {
        const src = this.loopSource(noise.pink);
        src.connect(gain);
        src.start();
        return { stop: () => { try { src.stop(); } catch { /* ignore */ } src.disconnect(); }, gain };
      }
      case "brown": {
        const src = this.loopSource(noise.brown);
        src.connect(gain);
        src.start();
        return { stop: () => { try { src.stop(); } catch { /* ignore */ } src.disconnect(); }, gain };
      }
      case "cafe": {
        // 咖啡馆（合成近似）：低沉底噪 + 缓慢起伏的人声嗡鸣 + 偶发杯碟轻响。
        const bed = this.loopSource(noise.brown);
        const lp = this.filter("lowpass", 300);
        bed.connect(lp);
        lp.connect(gain);
        bed.start();
        const murmur = this.loopSource(noise.white);
        const bp = this.filter("bandpass", 480, 0.8);
        const mg = ctx.createGain();
        mg.gain.value = 0.1;
        murmur.connect(bp);
        bp.connect(mg);
        mg.connect(gain);
        murmur.start();
        const t = setInterval(() => {
          mg.gain.setTargetAtTime(0.05 + Math.random() * 0.12, ctx.currentTime, 0.4);
          if (Math.random() < 0.3) {
            // 杯碟轻响：短促正弦泛音。
            const o = ctx.createOscillator();
            o.type = "sine";
            o.frequency.value = 1900 + Math.random() * 900;
            const og = ctx.createGain();
            const t0 = ctx.currentTime + 0.05;
            og.gain.setValueAtTime(0, t0);
            og.gain.linearRampToValueAtTime(0.05, t0 + 0.01);
            og.gain.exponentialRampToValueAtTime(0.001, t0 + 0.25);
            o.connect(og);
            og.connect(gain);
            o.start(t0);
            o.stop(t0 + 0.3);
          }
        }, 1200);
        timers.push(t);
        return {
          stop: () => {
            stopExtra();
            for (const s of [bed, murmur]) { try { s.stop(); } catch { /* ignore */ } s.disconnect(); }
          },
          gain,
        };
      }
      case "storm": {
        // 雷雨（合成近似）：雨声低通 + 随机低频轰鸣。
        const rainSrc = this.loopSource(noise.white);
        const lp = this.filter("lowpass", 700);
        rainSrc.connect(lp);
        lp.connect(gain);
        rainSrc.start();
        const t = setInterval(() => {
          if (Math.random() < 0.55) {
            // 一次远雷：50Hz 正弦包络 1.5–3 秒。
            const o = ctx.createOscillator();
            o.type = "sine";
            o.frequency.value = 48 + Math.random() * 14;
            const og = ctx.createGain();
            const t0 = ctx.currentTime + 0.05;
            const len = 1.5 + Math.random() * 1.5;
            og.gain.setValueAtTime(0, t0);
            og.gain.linearRampToValueAtTime(0.35, t0 + len * 0.3);
            og.gain.exponentialRampToValueAtTime(0.001, t0 + len);
            o.connect(og);
            og.connect(gain);
            o.start(t0);
            o.stop(t0 + len + 0.1);
          }
        }, 5000);
        timers.push(t);
        return {
          stop: () => {
            stopExtra();
            try { rainSrc.stop(); } catch { /* ignore */ }
            rainSrc.disconnect();
          },
          gain,
        };
      }
      default:
        // 录音类不走合成链。
        return { stop: () => undefined, gain };
    }
  }

  /** 开一个声音（用户手势中调用）。录音需先解码，失败返回 false。 */
  async start(id: AmbienceId, vol?: number): Promise<boolean> {
    const ctx = await this.wake();
    if (!ctx || !this.master || !this.buffers) return false;
    this.stop(id);
    const v = vol ?? this.volumes.get(id) ?? DEFAULT_AMBIENCE_VOL;
    this.volumes.set(id, v);
    const gain = ctx.createGain();
    gain.gain.value = v;
    gain.connect(this.master);
    const def = AMBIENCE_DEF_MAP[id];
    try {
      if (def.kind === "recording") {
        const buf = await this.loadRecording(id);
        if (!buf) {
          gain.disconnect();
          return false;
        }
        const stopLoop = this.startRecordingLoop(buf, gain);
        this.chains.set(id, { stop: () => { stopLoop(); gain.disconnect(); }, gain });
        return true;
      }
      const chain = this.buildSynthChain(id, gain);
      this.chains.set(id, chain);
      return true;
    } catch {
      gain.disconnect();
      return false;
    }
  }

  stop(id: AmbienceId) {
    const chain = this.chains.get(id);
    if (!chain) return;
    try {
      chain.stop();
    } catch {
      /* ignore */
    }
    chain.gain.disconnect();
    this.chains.delete(id);
  }

  /** 点一下：开/关，返回开后状态。 */
  async toggle(id: AmbienceId): Promise<boolean> {
    if (this.isActive(id)) {
      this.stop(id);
      return false;
    }
    return this.start(id);
  }

  setVolume(id: AmbienceId, v: number) {
    const vol = Math.min(1, Math.max(0, v));
    this.volumes.set(id, vol);
    const chain = this.chains.get(id);
    if (chain && this.ctx) {
      chain.gain.gain.setTargetAtTime(vol, this.ctx.currentTime, 0.1);
    }
  }

  setMuted(m: boolean) {
    this.mutedFlag = m;
    if (this.master && this.ctx) {
      this.master.gain.setTargetAtTime(m ? 0 : 1, this.ctx.currentTime, 0.1);
    }
  }

  /** 停掉全部声音（保留音量记忆，恢复时 startAll 可重开）。 */
  stopAll() {
    [...this.chains.keys()].forEach((id) => this.stop(id));
  }

  /** 按记忆重开全部已选声音（用户手势中调用）。 */
  async startAll(): Promise<boolean> {
    let ok = true;
    for (const id of [...this.volumes.keys()]) {
      if (!(await this.start(id))) ok = false;
    }
    return ok;
  }

  /** 当前状态（随进度保存）。 */
  getState(): AmbienceState {
    return {
      sounds: [...this.volumes.entries()].map(([id, vol]) => ({ id, vol })),
      muted: this.mutedFlag,
    };
  }

  /** 恢复保存的状态：只记音量与开关，不自动出声（等下一次用户手势再 startAll）。 */
  restore(state: AmbienceState | null | undefined) {
    if (!state) return;
    this.volumes.clear();
    for (const s of state.sounds ?? []) {
      if (AMBIENCE_DEFS.some((d) => d.id === s.id)) {
        this.volumes.set(s.id as AmbienceId, s.vol);
      }
    }
    this.mutedFlag = !!state.muted;
  }

  /** 已选（记忆中）但当前未出声的声音 id。 */
  get rememberedIds(): AmbienceId[] {
    return [...this.volumes.keys()];
  }
}
