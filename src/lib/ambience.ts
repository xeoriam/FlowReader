// 氛围音库（v4.1 §1）：全部为真实录音。
//
// 录音：SpritePilot 环境音组 12 首，CC0 1.0（公共领域），
//   + 咖啡馆（archive.org aporee，Public Domain Mark 1.0）
//   + 雷雨（archive.org，CC0 1.0），见 static/sounds/SOURCES.md。
//   全部下载进项目 static/sounds/（MP3），播放用双声源
//   交叉淡化循环消除 MP3 接缝；首次加载后进 Cache Storage，离线可用。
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
  | "cafe"
  | "storm";

export interface AmbienceDef {
  id: AmbienceId;
  label: string;
  hint: string;
  /** 真实录音的文件名（位于 static/sounds/）。 */
  file: string;
}

export const AMBIENCE_DEFS: AmbienceDef[] = [
  { id: "rain", label: "雨声", hint: "真实录音 · CC0", file: "rain.mp3" },
  { id: "wind", label: "风声", hint: "真实录音 · CC0", file: "wind.mp3" },
  { id: "ocean", label: "海浪", hint: "真实录音 · CC0", file: "ocean.mp3" },
  { id: "fire", label: "篝火", hint: "真实录音 · CC0", file: "campfire.mp3" },
  { id: "forest", label: "森林", hint: "真实录音 · CC0", file: "forest.mp3" },
  { id: "river", label: "溪流", hint: "真实录音 · CC0", file: "river.mp3" },
  { id: "cave", label: "洞穴", hint: "真实录音 · CC0", file: "cave.mp3" },
  { id: "night", label: "夏夜", hint: "蟋蟀 · 真实录音 · CC0", file: "night.mp3" },
  { id: "desert", label: "沙漠风", hint: "真实录音 · CC0", file: "desert-wind.mp3" },
  { id: "city", label: "城市夜", hint: "真实录音 · CC0", file: "city-night.mp3" },
  { id: "dungeon", label: "地牢", hint: "真实录音 · CC0", file: "dungeon.mp3" },
  { id: "roof", label: "屋檐雨", hint: "真实录音 · CC0", file: "rain-roof.mp3" },
  { id: "cafe", label: "咖啡馆", hint: "真实录音 · 公共领域", file: "cafe.mp3" },
  { id: "storm", label: "雷雨", hint: "真实录音 · CC0", file: "storm.mp3" },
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

  // ---------- 真实录音：Cache Storage 优先，解码后交叉淡化循环 ----------

  private soundUrl(id: AmbienceId): string {
    const def = AMBIENCE_DEF_MAP[id];
    return `${import.meta.env.BASE_URL}sounds/${def.file}`;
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

  /** 开一个声音（用户手势中调用）。录音需先解码，失败返回 false。 */
  async start(id: AmbienceId, vol?: number): Promise<boolean> {
    const ctx = await this.wake();
    if (!ctx || !this.master) return false;
    this.stop(id);
    const v = vol ?? this.volumes.get(id) ?? DEFAULT_AMBIENCE_VOL;
    this.volumes.set(id, v);
    const gain = ctx.createGain();
    gain.gain.value = v;
    gain.connect(this.master);
    try {
      const buf = await this.loadRecording(id);
      if (!buf) {
        gain.disconnect();
        return false;
      }
      const stopLoop = this.startRecordingLoop(buf, gain);
      this.chains.set(id, { stop: () => { stopLoop(); gain.disconnect(); }, gain });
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

  /**
   * 淡出后停止（v4.2 §3：睡眠定时到点用）：总音量在 fadeMs 内渐弱到 0，
   * 再停掉全部声音；随后把总音量恢复到静音/正常状态，方便下次重开。
   */
  fadeOutStop(fadeMs = 1500) {
    if (!this.ctx || !this.master || this.chains.size === 0) {
      this.stopAll();
      return;
    }
    const ctx = this.ctx;
    const master = this.master;
    master.gain.setTargetAtTime(0, ctx.currentTime, Math.max(0.1, fadeMs / 1000 / 3));
    setTimeout(() => {
      this.stopAll();
      try {
        master.gain.setTargetAtTime(this.mutedFlag ? 0 : 1, ctx.currentTime, 0.1);
      } catch {
        /* 忽略 */
      }
    }, fadeMs + 150);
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
