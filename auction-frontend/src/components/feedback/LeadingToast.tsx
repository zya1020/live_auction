import { AnimatePresence, motion } from 'framer-motion';

/**
 * LeadingToast — "🎉 领先！" 提示
 *
 * 用于本用户成功拍到第一（最高价）时。Framer Motion 的
 * `AnimatePresence` 让卸载时也能播放一段淡出动画。
 */
export interface LeadingToastProps {
  /** 控制可见性；外层一般用 1-2 秒的 setTimeout 来关闭 */
  visible: boolean;
}

export function LeadingToast({ visible }: LeadingToastProps) {
  return (
    <AnimatePresence>
      {visible && (
        <motion.div
          key="leading"
          initial={{ scale: 0, opacity: 0 }}
          animate={{ scale: 1, opacity: 1 }}
          exit={{ scale: 0, opacity: 0 }}
          transition={{ type: 'spring', stiffness: 320, damping: 20 }}
          role="status"
          aria-live="polite"
          style={{
            position: 'fixed',
            top: 24,
            left: '50%',
            transform: 'translateX(-50%)',
            zIndex: 1000,
            padding: '10px 18px',
            background: 'linear-gradient(135deg, #f6d365 0%, #fda085 100%)',
            color: '#fff',
            borderRadius: 24,
            fontSize: 16,
            fontWeight: 700,
            boxShadow: '0 6px 18px rgba(253, 160, 133, 0.45)',
            pointerEvents: 'none',
          }}
        >
          🎉 领先！
        </motion.div>
      )}
    </AnimatePresence>
  );
}

export default LeadingToast;
