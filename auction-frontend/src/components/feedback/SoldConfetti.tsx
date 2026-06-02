import { useMemo } from 'react';
import { AnimatePresence, motion } from 'framer-motion';

/**
 * SoldConfetti — "🎉 成交！" 全屏庆祝覆盖层
 *
 * 当用户拍得拍品时显示：1) 一个大幅"成交"标签；2) 自实现的彩色纸屑动画。
 *
 * 不引入额外 confetti 库——用 framer-motion 的 keyframes 给 36 颗随机彩色方块
 * 一个垂直下落 + 旋转 + 水平偏移的轨迹，3.5s 后整体淡出。
 *
 * 性能注意：纸屑只在 `visible` 为 true 的 3.5s 内挂载；
 * `prefers-reduced-motion` 用户只看到静态"成交"标签。
 */

const CONFETTI_COUNT = 36;
const CONFETTI_COLORS = ['#f6d365', '#fda085', '#e74c3c', '#9b59b6', '#3498db', '#2ecc71', '#1abc9c'];

interface ConfettiPiece {
  id: number;
  color: string;
  x: number; // 0-100 (vw %)
  delay: number;
  rotate: number;
  drift: number; // 水平偏移 (-30 ~ 30 vw)
  duration: number;
}

function generateConfetti(): ConfettiPiece[] {
  return Array.from({ length: CONFETTI_COUNT }, (_, i) => ({
    id: i,
    color: CONFETTI_COLORS[i % CONFETTI_COLORS.length],
    x: Math.random() * 100,
    delay: Math.random() * 0.4,
    rotate: Math.random() * 720,
    drift: (Math.random() - 0.5) * 60,
    duration: 1.8 + Math.random() * 1.4,
  }));
}

export interface SoldConfettiProps {
  visible: boolean;
}

export function SoldConfetti({ visible }: SoldConfettiProps) {
  const prefersReducedMotion = useMemo(
    () =>
      typeof window !== 'undefined' &&
      window.matchMedia &&
      window.matchMedia('(prefers-reduced-motion: reduce)').matches,
    [],
  );

  // 每次显示时重新生成一份位置；用 useMemo 缓存在 visible 内复用即可
  const pieces = useMemo(() => generateConfetti(), [visible]);

  return (
    <AnimatePresence>
      {visible && (
        <motion.div
          key="sold-overlay"
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          exit={{ opacity: 0 }}
          transition={{ duration: 0.2 }}
          role="status"
          aria-live="assertive"
          style={{
            position: 'fixed',
            inset: 0,
            zIndex: 1100,
            pointerEvents: 'none',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
          }}
        >
          {!prefersReducedMotion &&
            pieces.map((p) => (
              <motion.span
                key={p.id}
                initial={{ y: '-15vh', x: 0, rotate: 0, opacity: 1 }}
                animate={{
                  y: '110vh',
                  x: `${p.drift}vw`,
                  rotate: p.rotate,
                  opacity: [1, 1, 0.6, 0],
                }}
                transition={{
                  duration: p.duration,
                  delay: p.delay,
                  ease: 'easeIn',
                }}
                style={{
                  position: 'absolute',
                  left: `${p.x}vw`,
                  top: 0,
                  width: 10,
                  height: 14,
                  background: p.color,
                  borderRadius: 2,
                }}
              />
            ))}

          <motion.div
            initial={{ scale: 0.2, opacity: 0 }}
            animate={{ scale: [0.2, 1.15, 1], opacity: 1 }}
            exit={{ scale: 0.6, opacity: 0 }}
            transition={{ duration: 0.55, ease: 'easeOut' }}
            style={{
              padding: '20px 36px',
              borderRadius: 18,
              background: 'linear-gradient(135deg, #ff6f61 0%, #ff9966 100%)',
              color: '#fff',
              fontSize: 32,
              fontWeight: 800,
              letterSpacing: 2,
              boxShadow: '0 14px 40px rgba(255, 111, 97, 0.5)',
            }}
          >
            🎉 成交！
          </motion.div>
        </motion.div>
      )}
    </AnimatePresence>
  );
}

export default SoldConfetti;
