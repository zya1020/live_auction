import { AnimatePresence, motion } from 'framer-motion';

/**
 * OutbidToast — "⚡ 被超越！" 提示
 *
 * 当前用户原本是第一名，被其他用户出价反超时弹出。
 * 与 LeadingToast 不同的是方向：屏幕右侧滑入 + 抖动，视觉上
 * 更"被夺走"的感觉。
 */
export interface OutbidToastProps {
  visible: boolean;
}

export function OutbidToast({ visible }: OutbidToastProps) {
  return (
    <AnimatePresence>
      {visible && (
        <motion.div
          key="outbid"
          initial={{ x: 60, opacity: 0 }}
          animate={{ x: 0, opacity: 1 }}
          exit={{ x: 60, opacity: 0 }}
          transition={{ type: 'spring', stiffness: 360, damping: 22 }}
          role="status"
          aria-live="assertive"
          style={{
            position: 'fixed',
            top: 72,
            right: 16,
            zIndex: 1000,
            padding: '10px 18px',
            background: '#e74c3c',
            color: '#fff',
            borderRadius: 8,
            fontSize: 15,
            fontWeight: 700,
            boxShadow: '0 6px 18px rgba(231, 76, 60, 0.45)',
            pointerEvents: 'none',
          }}
        >
          ⚡ 被超越！
        </motion.div>
      )}
    </AnimatePresence>
  );
}

export default OutbidToast;
