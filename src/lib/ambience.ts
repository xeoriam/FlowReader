// 氛围音库（v2 §1）：全部用 Web Audio API 程序化合成，零版权风险、
// 零音频文件、无需联网。参考 Moodist：声音以小圆片横排呈现，可多选混音。
// 朗读走系统语音（见 tts.ts），不走这条通道。

import type { AmbienceState } from "./types";

export type AmbienceId =
  | "rain"
  | "white"
  | "pink"
  | "brown"
  | "ocean"
  | "fire"
  | "wind"
  | "forest";

export interface AmbienceDef {
  id: AmbienceId;
  label: string;
  hint: string;
}

export const AMBIENCE_DEFS: AmbienceDef[] = [
  { id: "rain", label: "雨声", hint: "白噪音过低通" },
  { id: "white", label: "白噪音", hint: "全频段" },
  { id: "pink", label: "粉红噪音", hint: "柔和低频" },
  { id: "brown", label: "棕噪音", hint: "深沉低频" },
  { id: "ocean", label: "海浪", hint: "潮汐起伏" },
  { id: "fire", label: "篝火", hint: "暖底加爆裂声" },
  { id: "wind", label: "风声", hint: "缓慢扫频" },
  { id: "forest", label: "森林", hint: "鸟鸣加轻底噪" },
];

export const DEFAULT_AMBIENCE_VOL = 0.15;

interface Chain {
  stop: () => void;
  gain: GainNode;
}

export class AmbienceMixer {
  private ctx: AudioContext | null = null;
  private master: GainNode | null = null;
  private buffers: Record<"white" | "pink" | "brown", AudioBuffer> | null = null;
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

  private ensureContext(): AudioContext | null {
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
      if (this.ctx.state === "suspended") void this.ctx.resume();
      return this.ctx;
    } catch {
      return null;
    }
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

  /** 造一条声音链并接入总线；返回停用函数。 */
  private buildChain(id: AmbienceId, gain: GainNode): Chain {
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
      case "rain": {
        const src = this.loopSource(noise.white);
        const lp = this.filter("lowpass", 1000);
        src.connect(lp);
        lp.connect(gain);
        src.start();
        return { stop: () => { try { src.stop(); } catch { /* ignore */ } src.disconnect(); lp.disconnect(); }, gain };
      }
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
      case "ocean": {
        const src = this.loopSource(noise.white);
        const bp = this.filter("bandpass", 500, 0.6);
        src.connect(bp);
        bp.connect(gain);
        src.start();
        // 潮汐 LFO：0.08Hz 调制增益。
        const lfo = ctx.createOscillator();
        lfo.frequency.value = 0.08;
        const depth = ctx.createGain();
        depth.gain.value = 0.35;
        lfo.connect(depth);
        depth.connect(gain.gain);
        lfo.start();
        oscs.push(lfo);
        return { stop: () => { stopExtra(); try { src.stop(); } catch { /* ignore */ } src.disconnect(); }, gain };
      }
      case "fire": {
        // 暖底：棕噪过低通。
        const bed = this.loopSource(noise.brown);
        const lp = this.filter("lowpass", 320);
        bed.connect(lp);
        lp.connect(gain);
        bed.start();
        // 爆裂声：白噪过带通，随机调制增益制造噼啪感。
        const crackle = this.loopSource(noise.white);
        const bp = this.filter("bandpass", 2400, 2);
        const cg = ctx.createGain();
        cg.gain.value = 0.12;
        crackle.connect(bp);
        bp.connect(cg);
        cg.connect(gain);
        crackle.start();
        const t = setInterval(() => {
          cg.gain.setTargetAtTime(Math.random() * 0.5, ctx.currentTime, 0.03);
        }, 140);
        timers.push(t);
        return {
          stop: () => {
            stopExtra();
            for (const s of [bed, crackle]) { try { s.stop(); } catch { /* ignore */ } s.disconnect(); }
          },
          gain,
        };
      }
      case "wind": {
        const src = this.loopSource(noise.white);
        const bp = this.filter("bandpass", 420, 0.7);
        src.connect(bp);
        bp.connect(gain);
        src.start();
        // 缓慢扫频：0.05Hz 调制中心频率。
        const lfo = ctx.createOscillator();
        lfo.frequency.value = 0.05;
        const depth = ctx.createGain();
        depth.gain.value = 260;
        lfo.connect(depth);
        depth.connect(bp.frequency);
        lfo.start();
        oscs.push(lfo);
        return { stop: () => { stopExtra(); try { src.stop(); } catch { /* ignore */ } src.disconnect(); }, gain };
      }
      case "forest": {
        // 极轻底噪 + 随机鸟鸣啁啾。
        const bed = this.loopSource(noise.white);
        const hp = this.filter("highpass", 3500);
        const bedGain = ctx.createGain();
        bedGain.gain.value = 0.05;
        bed.connect(hp);
        hp.connect(bedGain);
        bedGain.connect(gain);
        bed.start();
        const chirp = () => {
          if (!this.ctx) return;
          const n = 2 + Math.floor(Math.random() * 3);
          for (let k = 0; k < n; k++) {
            const t0 = this.ctx.currentTime + k * 0.11 + Math.random() * 0.03;
            const o = this.ctx.createOscillator();
            o.type = "sine";
            const f = 2400 + Math.random() * 1800;
            o.frequency.setValueAtTime(f, t0);
            o.frequency.exponentialRampToValueAtTime(Math.max(1200, f - 900), t0 + 0.09);
            const g = this.ctx.createGain();
            g.gain.setValueAtTime(0, t0);
            g.gain.linearRampToValueAtTime(0.12, t0 + 0.02);
            g.gain.exponentialRampToValueAtTime(0.001, t0 + 0.1);
            o.connect(g);
            g.connect(gain);
            o.start(t0);
            o.stop(t0 + 0.12);
          }
        };
        const t = setInterval(
          () => {
            if (Math.random() < 0.85) chirp();
          },
          2200,
        );
        timers.push(t);
        return {
          stop: () => {
            stopExtra();
            try { bed.stop(); } catch { /* ignore */ }
            bed.disconnect();
          },
          gain,
        };
      }
    }
  }

  /** 开一个声音（用户手势中调用）。失败返回 false。 */
  start(id: AmbienceId, vol?: number): boolean {
    const ctx = this.ensureContext();
    if (!ctx || !this.master || !this.buffers) return false;
    this.stop(id);
    const v = vol ?? this.volumes.get(id) ?? DEFAULT_AMBIENCE_VOL;
    this.volumes.set(id, v);
    const gain = ctx.createGain();
    gain.gain.value = v;
    gain.connect(this.master);
    try {
      const chain = this.buildChain(id, gain);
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
  toggle(id: AmbienceId): boolean {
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
  startAll(): boolean {
    let ok = true;
    for (const id of [...this.volumes.keys()]) {
      if (!this.start(id)) ok = false;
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
