// 音效总线（v5）：8 个 UI 微音效 + 混音闪避 + 设置持久化。
//
// 素材：全部为 CC0 真实录音（Freesound 公开预览 MP3，来源见
// static/sounds/SOURCES.md 的 SFX 段落）。文件不裁不剪，按交接文档的
// 参数在播放时裁取片段并淡出（startAt / duration / fadeFrom），
// 既保留原始素材，又得到和方案一致的听感。
//
// 架构（与 ambience.ts 的 AmbienceMixer 平行）：
// - 全部走 Web Audio（不用 <audio> 标签：延迟大、不好混音）。
// - 文件极小，按需懒加载，进 Cache Storage（flowreader-sounds-v1）离线可用。
// - 朗读（TTS）出声时音效自动压到 30%，朗读停 0.5 秒后恢复（闪避）。
// - 加载失败静默跳过：不报错、不弹提示，绝不打断阅读。
// - 同一音效 50ms 内重复触发只响一次（防连续点按爆音）。

export type SfxId =
  | "click"
  | "page-chime"
  | "bookmark-pop"
  | "timer-chime"
  | "chapter-done"
  | "jump-blip"
  | "error-thud"
  | "flow-tick";

export type SfxGroup = "ops" | "chapter" | "timer" | "flow";

interface SfxDef {
  /** static/sounds/sfx/ 下的文件名。 */
  file: string;
  /** 分项开关归组。 */
  group: SfxGroup;
  /** 从原录音的第几秒开始取（交接文档里的裁剪点）。 */
  startAt?: number;
  /** 取多长（秒）；不填为整段。 */
  duration?: number;
  /** 从裁剪起点的第几秒开始淡出到 0。 */
  fadeFrom?: number;
  /** 相对音量（0–1，叠加在总线音量之上）。 */
  gain?: number;
}

const SFX_DEFS: Record<SfxId, SfxDef> = {
  click: { file: "click.mp3", group: "ops" },
  "page-chime": {
    file: "page-chime.mp3",
    group: "chapter",
    duration: 0.8,
    fadeFrom: 0.5,
  },
  "bookmark-pop": { file: "bookmark-pop.mp3", group: "ops" },
  "timer-chime": {
    file: "timer-chime.mp3",
    group: "timer",
    duration: 1.5,
    fadeFrom: 1.0,
  },
  "chapter-done": { file: "chapter-done.mp3", group: "chapter" },
  "jump-blip": {
    file: "jump-blip.mp3",
    group: "ops",
    startAt: 0.27,
    duration: 0.11,
    fadeFrom: 0.08,
  },
  "error-thud": {
    file: "error-thud.mp3",
    group: "ops",
    startAt: 5.05,
    duration: 0.13,
    fadeFrom: 0.1,
  },
  "flow-tick": {
    file: "flow-tick.mp3",
    group: "flow",
    duration: 0.08,
    fadeFrom: 0.05,
    gain: 0.6,
  },
};

export interface SfxSettings {
  /** 音效总开关。 */
  enabled: boolean;
  /** 音效音量（0–1，默认 0.5；与氛围音 0.15、朗读音量分开）。 */
  volume: number;
  /** 操作音（点按、书签、跳转、出错）。 */
  ops: boolean;
  /** 章节提示音（切章、读完一章）。 */
  chapter: boolean;
  /** 定时结束音。 */
  timer: boolean;
  /** 逐行流动 tick（默认关，需手动开）。 */
  flow: boolean;
  /** 关键操作触觉反馈（默认开；iOS 不支持时静默跳过）。 */
  haptics: boolean;
}

export const DEFAULT_SFX_SETTINGS: SfxSettings = {
  enabled: true,
  volume: 0.5,
  ops: true,
  chapter: true,
  timer: true,
  flow: false,
  haptics: true,
};

const SETTINGS_KEY = "flowreader-sfx";
/** 与氛围音共用同一个缓存仓（都是 static/sounds 下的 MP3）。 */
const SOUND_CACHE = "flowreader-sounds-v1";

export class SfxMixer {
  settings: SfxSettings = { ...DEFAULT_SFX_SETTINGS };

  private ctx: AudioContext | null = null;
  private master: GainNode | null = null;
  private buffers = new Map<SfxId, AudioBuffer>();
  private loading = new Map<SfxId, Promise<AudioBuffer | null>>();
  private lastAt = new Map<SfxId, number>();
  private ducked = false;
  private unduckTimer: ReturnType<typeof setTimeout> | null = null;

  constructor() {
    this.loadSettings();
  }

  loadSettings() {
    try {
      const raw = localStorage.getItem(SETTINGS_KEY);
      if (raw) {
        this.settings = { ...DEFAULT_SFX_SETTINGS, ...JSON.parse(raw) };
      }
    } catch {
      /* 隐私模式 / 无 localStorage：用默认值 */
    }
  }

  /** 改设置并持久化（总开关/音量/分项/触觉都走这里）。 */
  saveSettings(patch: Partial<SfxSettings>) {
    this.settings = { ...this.settings, ...patch };
    try {
      localStorage.setItem(SETTINGS_KEY, JSON.stringify(this.settings));
    } catch {
      /* 忽略 */
    }
    this.applyMasterGain();
  }

  /** 创建 AudioContext 并等待它真正进入 running（和 ambience/tts 同一套 wake 逻辑）。 */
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
        this.master.gain.value = this.targetGain();
        this.master.connect(this.ctx.destination);
      }
      if (this.ctx.state === "suspended") {
        try {
          await this.ctx.resume();
        } catch {
          /* 仍 suspended：调用方跳过播放 */
        }
      }
      return this.ctx;
    } catch {
      return null;
    }
  }

  private targetGain(): number {
    if (!this.settings.enabled) return 0;
    return this.settings.volume * (this.ducked ? 0.3 : 1);
  }

  private applyMasterGain() {
    if (!this.ctx || !this.master) return;
    try {
      this.master.gain.setTargetAtTime(
        this.targetGain(),
        this.ctx.currentTime,
        0.03,
      );
    } catch {
      /* 忽略 */
    }
  }

  /** TTS 出声时压低音效（30%）；停止后 0.5 秒恢复。 */
  setDucked(v: boolean) {
    if (this.unduckTimer) {
      clearTimeout(this.unduckTimer);
      this.unduckTimer = null;
    }
    if (v) {
      this.ducked = true;
      this.applyMasterGain();
      return;
    }
    this.unduckTimer = setTimeout(() => {
      this.unduckTimer = null;
      this.ducked = false;
      this.applyMasterGain();
    }, 500);
  }

  /** 触觉反馈：只在关键操作（书签、切章、定时）调用；不支持时静默。 */
  haptic(pattern: number | number[] = 10) {
    if (!this.settings.haptics) return;
    try {
      navigator.vibrate?.(pattern);
    } catch {
      /* iOS 等不支持：跳过 */
    }
  }

  private groupOn(group: SfxGroup): boolean {
    const s = this.settings;
    if (!s.enabled) return false;
    if (group === "ops") return s.ops;
    if (group === "chapter") return s.chapter;
    if (group === "timer") return s.timer;
    return s.flow;
  }

  /** 取一个音效的解码 buffer：内存 → Cache Storage → 网络；失败返回 null。 */
  private load(id: SfxId): Promise<AudioBuffer | null> {
    const cached = this.buffers.get(id);
    if (cached) return Promise.resolve(cached);
    const pending = this.loading.get(id);
    if (pending) return pending;
    const p = (async (): Promise<AudioBuffer | null> => {
      const ctx = await this.wake();
      if (!ctx) return null;
      const url = `${import.meta.env.BASE_URL}sounds/sfx/${SFX_DEFS[id].file}`;
      try {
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
          // 无 Cache Storage（旧 WebView / 隐私模式）：直接走网络。
          resp = await fetch(url);
          if (!resp.ok) return null;
        }
        const buf = await ctx.decodeAudioData(await resp.arrayBuffer());
        this.buffers.set(id, buf);
        return buf;
      } catch {
        return null;
      }
    })();
    this.loading.set(id, p);
    void p.then((b) => {
      if (!b) this.loading.delete(id);
    });
    return p;
  }

  /** 播放一个音效；未启用/未加载出来时静默跳过。 */
  async play(id: SfxId): Promise<void> {
    if (!this.groupOn(SFX_DEFS[id].group)) return;
    const now = performance.now();
    if (now - (this.lastAt.get(id) ?? -1e9) < 50) return;
    this.lastAt.set(id, now);
    const ctx = await this.wake();
    if (!ctx || !this.master || ctx.state !== "running") return;
    const buf = await this.load(id);
    if (!buf) return;
    const def = SFX_DEFS[id];
    const src = ctx.createBufferSource();
    src.buffer = buf;
    const g = ctx.createGain();
    src.connect(g);
    g.connect(this.master);
    const start = ctx.currentTime + 0.005;
    const offset = Math.min(
      Math.max(0, def.startAt ?? 0),
      Math.max(0, buf.duration - 0.02),
    );
    const dur = Math.min(
      def.duration ?? buf.duration - offset,
      buf.duration - offset,
    );
    const level = def.gain ?? 1;
    g.gain.setValueAtTime(level, start);
    if (def.fadeFrom !== undefined && def.fadeFrom < dur) {
      g.gain.setValueAtTime(level, start + def.fadeFrom);
      g.gain.linearRampToValueAtTime(0, start + dur);
    }
    src.start(start, offset, dur);
    src.onended = () => {
      try {
        src.disconnect();
        g.disconnect();
      } catch {
        /* 忽略 */
      }
    };
  }
}

/** 全 App 共用的音效实例（首页与阅读页同一份设置）。 */
export const sfx = new SfxMixer();
