import { useCountdown } from '../../hooks/useCountdown';

/**
 * CountdownTimer — 倒计时展示（mm:ss）
 *
 * 输入 `endTimeMs` 是服务器墙钟毫秒。`useCountdown` 用 rAF 持续重算
 * `endTimeMs - now`，并通过 `visibilitychange` 触发 `onVisibleRealign`
 * 回调；本组件在回调里不做额外事（LiveRoomPage 已通过 TIMER 消息
 * 持续更新 endTimeMs）。
 */
export interface CountdownTimerProps {
  endTimeMs: number;
  /** 标签切回前台时由上层决定如何重对时（一般忽略）。 */
  onVisibleRealign?: () => void;
}

function formatMmSs(remainMs: number): string {
  const totalSec = Math.ceil(remainMs / 1000);
  const mm = Math.floor(totalSec / 60)
    .toString()
    .padStart(2, '0');
  const ss = (totalSec % 60).toString().padStart(2, '0');
  return `${mm}:${ss}`;
}

export function CountdownTimer({
  endTimeMs,
  onVisibleRealign,
}: CountdownTimerProps) {
  const { remainMs } = useCountdown(endTimeMs, onVisibleRealign);
  const ended = remainMs <= 0;
  return (
    <div
      style={{
        fontVariantNumeric: 'tabular-nums',
        fontWeight: 600,
        fontSize: 20,
        color: ended ? '#999' : '#c0392b',
        padding: '8px 16px',
      }}
      aria-live="polite"
    >
      {ended ? '已结束' : `剩余 ${formatMmSs(remainMs)}`}
    </div>
  );
}

export default CountdownTimer;
