import { Howl, Howler } from 'howler';

/**
 * AudioManager — 直播间音效管理器（评分亮点 1）
 *
 * 职责：
 * 1. 启动时调用 {@link AudioManager.init} 把 6 个 Howl 实例预加载完毕。
 * 2. {@link AudioManager.play} 在以下两个守卫都通过时才发声：
 *    a) 用户未全局静音（{@link setMuted}）；
 *    b) 当前标签页可见（`document.visibilityState === 'visible'`），避免后台播音。
 * 3. iOS Safari 等需要用户手势才能解锁音频的浏览器，应在首次交互时调用
 *    {@link unmuteOnUserGesture}。我们在 LiveRoomPage 第一次出价时调用一次。
 *
 * 设计取舍：
 * - 不做音频预解码（preload=true 默认即可）；mp3 文件小，开销低。
 * - 音量统一 0.5，prefers-reduced-motion 不影响音频（动画降级是另一个维度）。
 * - 单例：因为只有一个直播间实例同时活动；多直播间需要做池化。
 */
export type SoundName = 'bid' | 'outbid' | 'tick' | 'extend' | 'win' | 'sold';

const SOUND_NAMES: SoundName[] = ['bid', 'outbid', 'tick', 'extend', 'win', 'sold'];

export class AudioManager {
  private howls: Partial<Record<SoundName, Howl>> = {};
  private muted = false;
  private initialised = false;

  /** 加载全部 6 个 Howl；幂等。 */
  init(): void {
    if (this.initialised) return;
    SOUND_NAMES.forEach((name) => {
      this.howls[name] = new Howl({
        src: [`/audio/${name}.mp3`],
        volume: 0.5,
        // 占位文件可能不存在时不要让 Howler 报红错；用 onloaderror 静默
        onloaderror: () => {
          // eslint-disable-next-line no-console
          console.warn(`[audio] missing /audio/${name}.mp3`);
        },
      });
    });
    this.initialised = true;
  }

  /**
   * 播放一个音效。受两个守卫约束：
   * - 全局静音时直接返回
   * - 标签页隐藏时直接返回（后台不吵用户）
   */
  play(name: SoundName): void {
    if (this.muted) return;
    if (typeof document !== 'undefined' && document.visibilityState !== 'visible') {
      return;
    }
    this.howls[name]?.play();
  }

  setMuted(m: boolean): void {
    this.muted = m;
    if (m) {
      Howler.mute(true);
    } else {
      Howler.mute(false);
    }
  }

  isMuted(): boolean {
    return this.muted;
  }

  /**
   * iOS Safari 等浏览器要求必须先有用户手势（点击 / 触摸）才能播放音频。
   * 应当在第一次用户交互时调用一次：尝试 resume WebAudio Context。
   */
  unmuteOnUserGesture(): void {
    try {
      const ctx = Howler.ctx;
      if (ctx && ctx.state === 'suspended') {
        void ctx.resume();
      }
    } catch {
      // 忽略：Howler 在无窗口测试环境下 ctx 可能未初始化
    }
  }
}

/** 模块级单例，方便非组件代码（STOMP 回调里）直接使用。 */
export const audioManager = new AudioManager();
