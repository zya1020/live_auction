import { AnimatePresence, motion } from 'framer-motion';

/**
 * ExtendBanner — "时间延长 +Ns" 顶部条幅
 *
 * 当服务端发送 EXTEND / BID.newEndTimeMs 时显示。3 秒后自动消失。
 * 横幅在屏幕顶部居中下滑入，比 toast 占据更多注意力，因为延时事件
 * 直接影响出价策略。
 */
export interface ExtendBannerProps {
  visible: boolean;
  /** 实际延长的秒数（来自 ExtendMessage.extendSeconds） */
  seconds?: number;
}

export function ExtendBanner({ visible, seconds }: ExtendBannerProps) {
  return (
    <AnimatePresence>
      {visible && (
        <motion.div
          key="extend"
          initial={{ y: -50, opacity: 0 }}
          animate={{ y: 0, opacity: 1 }}
          exit={{ y: -50, opacity: 0 }}
          transition={{ duration: 0.28, ease: 'easeOut' }}
          role="status"
          aria-live="polite"
          style={{
            position: 'fixed',
            top: 0,
            left: 0,
            right: 0,
            zIndex: 999,
            padding: '12px 16px',
            background: '#2c3e50',
            color: '#f1c40f',
            fontSize: 15,
            fontWeight: 700,
            textAlign: 'center',
            boxShadow: '0 4px 10px rgba(0,0,0,0.15)',
            pointerEvents: 'none',
          }}
        >
          ⏰ 时间延长 {seconds != null ? `+${seconds}s` : ''}
        </motion.div>
      )}
    </AnimatePresence>
  );
}

export default ExtendBanner;
