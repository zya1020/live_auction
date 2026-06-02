import { useCallback, useEffect, useRef, useState } from 'react';

/**
 * useCountdown — 基于 rAF 的毫秒级倒计时（决策 5）
 *
 * 设计要点：
 * - 1s 间隔的 `setInterval` 在浏览器后台会被节流到 1Hz 以下，
 *   `requestAnimationFrame` 同样会被暂停，但用 rAF 可以在前台保持
 *   60fps 平滑显示，并且当标签切回前台后立即重对时。
 * - `endTimeMs` 是服务器墙钟时间（来自 TIMER 消息），不是相对偏移；
 *   因此客户端只需要 `endTimeMs - now` 即得剩余时间，无累积漂移。
 * - `visibilitychange` 监听：当标签从隐藏切回可见时强制触发一次
 *   "上层重对时" 回调，父组件可以重新设置 `endTimeMs`（从最近的
 *   TIMER 消息中取），避免后台冻结期间的长时延误差。
 *
 * @param initialEndTimeMs 初始结束时间（毫秒，服务器墙钟）
 * @param onVisibleRealign 标签切回前台时触发的回调，用于上层重新同步
 * @returns `{ remainMs, setEndTimeMs }` 当前剩余毫秒数 + 重设方法
 */
export function useCountdown(
  initialEndTimeMs: number,
  onVisibleRealign?: () => void,
) {
  const [endTimeMs, setEndTimeMs] = useState<number>(initialEndTimeMs);
  const [remainMs, setRemainMs] = useState<number>(
    Math.max(0, initialEndTimeMs - Date.now()),
  );

  // `performance.now()` 不受系统墙钟跳变影响（NTP 校时 / 手动改时），
  // 但与服务器墙钟不直接对应；这里用首帧的偏移把两者联系起来。
  const offsetRef = useRef<number>(Date.now() - performance.now());

  useEffect(() => {
    let raf = 0;
    const tick = () => {
      const now = performance.now() + offsetRef.current;
      setRemainMs(Math.max(0, endTimeMs - now));
      if (endTimeMs - now > 0) {
        raf = requestAnimationFrame(tick);
      }
    };
    raf = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(raf);
  }, [endTimeMs]);

  useEffect(() => {
    if (!onVisibleRealign) return;
    const handler = () => {
      if (document.visibilityState === 'visible') {
        // 后台冻结期间 rAF 不会跑，切回前台时主动通知上层重对时
        // （一般通过最近一条 TIMER 消息的 serverNowMs / endTimeMs 校正）。
        onVisibleRealign();
      }
    };
    document.addEventListener('visibilitychange', handler);
    return () => document.removeEventListener('visibilitychange', handler);
  }, [onVisibleRealign]);

  const updateEndTime = useCallback((next: number) => {
    setEndTimeMs(next);
  }, []);

  return { remainMs, setEndTimeMs: updateEndTime };
}

export default useCountdown;
