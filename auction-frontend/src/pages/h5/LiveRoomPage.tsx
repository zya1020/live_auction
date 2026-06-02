import { useEffect, useMemo, useRef, useState } from 'react';
import { useParams } from 'react-router-dom';
import axios from 'axios';

import { useAuctionRoom } from '../../hooks/useAuctionRoom';
import type { BidBroadcast, ExtendMessage, FinishedMessage, TimerMessage } from '../../ws/messageTypes';
import { BiddingPanel } from './BiddingPanel';
import { CountdownTimer } from './CountdownTimer';
import { LiveStream } from './LiveStream';
import { RankingPanel, type BidEntry } from './RankingPanel';
import { audioManager } from '../../audio/AudioManager';
import { LeadingToast } from '../../components/feedback/LeadingToast';
import { OutbidToast } from '../../components/feedback/OutbidToast';
import { ExtendBanner } from '../../components/feedback/ExtendBanner';
import { SoldConfetti } from '../../components/feedback/SoldConfetti';

/**
 * LiveRoomPage — 直播间主页
 *
 * 集成：
 * 1. 拉取 GET /api/auction/{id} 拿商品/规则信息
 * 2. 挂载 <LiveStream> 播放 mp4 占位或真实流
 * 3. STOMP 订阅 /topic/auction/{id}，处理 BID/TIMER/EXTEND/FINISHED 等
 * 4. <CountdownTimer> 倒计时（rAF，决策 5）
 * 5. <BiddingPanel> 出价
 * 6. <RankingPanel> 实时榜单
 * 7. 反馈层（Task 4.5）：leading / outbid / extend / sold 触发动画 + 音效 + 振动
 *
 * 设计取舍：
 * - `currentUserId` 没有 auth store 前为 null，反馈层只在有值时触发。
 *   当前 demo 没有登录态，但接线已经留好。
 * - `LeadingToast` 和 `OutbidToast` 用布尔 state + setTimeout 自管理可见时长
 *   （2.2s），避免引入 antd-mobile Toast 的额外依赖与生命周期。
 * - 振动 (`navigator.vibrate(200)`) 仅在 outbid 时调用，符合"被超越最值得
 *   物理提醒"的产品直觉。
 */

interface AuctionRule {
  startPrice: string;
  increment: string;
  maxPrice: string | null;
}

interface AuctionDetail {
  id: number;
  title: string;
  coverUrl: string | null;
  description: string | null;
  liveStreamUrl: string | null;
  status: string;
  /** ISO 字符串，axios 默认反序列化 */
  startTime: string;
  endTime: string;
  rule: AuctionRule;
}

interface ApiEnvelope<T> {
  code: number;
  message: string;
  data: T;
}

const TOAST_VISIBLE_MS = 2200;
const BANNER_VISIBLE_MS = 3000;
const CONFETTI_VISIBLE_MS = 3500;

export function LiveRoomPage() {
  const { id } = useParams<{ id: string }>();
  const auctionId = id ?? '';

  const [auction, setAuction] = useState<AuctionDetail | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);

  // 当前用户 id：没有 auth store 前为 null；保留接线点，等后端登录态打通
  // 再用 `useAuthStore(s => s.userId)` 之类替换。也可以从 localStorage 取。
  const [currentUserId, setCurrentUserId] = useState<number | null>(null);
  useEffect(() => {
    try {
      const raw = localStorage.getItem('current_user_id');
      if (raw && /^\d+$/.test(raw)) setCurrentUserId(Number(raw));
    } catch {
      // ignore — localStorage 在隐私模式可能被禁用
    }
  }, []);

  // 从 AuctionDetail 推出 endTimeMs（服务器返回 ISO 字符串）
  const initialEndTimeMs = useMemo(() => {
    if (!auction) return Date.now();
    const t = Date.parse(auction.endTime);
    return Number.isFinite(t) ? t : Date.now();
  }, [auction]);

  // endTimeMs 会被 TIMER 消息和 BID 消息不断更新
  const [endTimeMs, setEndTimeMs] = useState<number>(initialEndTimeMs);
  useEffect(() => {
    setEndTimeMs(initialEndTimeMs);
  }, [initialEndTimeMs]);

  // 当前价：优先用最近一次 BID 广播，其次是 AuctionDetail.startPrice
  const [currentPrice, setCurrentPrice] = useState<string>('0');
  useEffect(() => {
    if (auction) setCurrentPrice(auction.rule.startPrice);
  }, [auction]);

  // 排名表
  const [ranking, setRanking] = useState<BidEntry[]>([]);

  // 反馈可见性
  const [showLeading, setShowLeading] = useState(false);
  const [showOutbid, setShowOutbid] = useState(false);
  const [showExtend, setShowExtend] = useState(false);
  const [extendSeconds, setExtendSeconds] = useState<number | undefined>(undefined);
  const [showSold, setShowSold] = useState(false);

  // 第一次出价后解锁 iOS Safari 的音频上下文
  const audioUnlockedRef = useRef(false);

  // AudioManager 初始化一次（6 个 Howl 预加载）
  useEffect(() => {
    audioManager.init();
  }, []);

  // 服务器墙钟偏移：首条 TIMER 时校准；后续不再需要，因为 rAF 用
  // 客户端墙钟 + 一次性 offset。
  useEffect(() => {
    let mounted = true;
    if (!auctionId) return;
    axios
      .get<ApiEnvelope<AuctionDetail>>(`/api/auction/${auctionId}`)
      .then((r) => {
        if (!mounted) return;
        setAuction(r.data.data);
        setCurrentPrice(r.data.data.rule.startPrice);
      })
      .catch((err) => {
        if (!mounted) return;
        setLoadError(err?.message ?? 'load failed');
      });
    return () => {
      mounted = false;
    };
  }, [auctionId]);

  // STOMP 接入
  const { connectionStatus, sendBid } = useAuctionRoom({
    auctionId,
    handlers: {
      onBid: (b: BidBroadcast) => {
        // 1. 更新当前价
        setCurrentPrice(b.currentPrice);
        // 2. 更新 endTimeMs（如果服务端有延长） + 触发 ExtendBanner
        if (b.newEndTimeMs && b.newEndTimeMs > 0) {
          setEndTimeMs((prev) => {
            if (b.newEndTimeMs > prev) {
              const deltaSec = Math.round((b.newEndTimeMs - prev) / 1000);
              if (deltaSec > 0) {
                setExtendSeconds(deltaSec);
                setShowExtend(true);
                audioManager.play('extend');
                window.setTimeout(() => setShowExtend(false), BANNER_VISIBLE_MS);
              }
            }
            return b.newEndTimeMs;
          });
        }
        // 3. 更新排名（同 userId 后到的覆盖前面的）
        //    排序在更新完后用于反馈判断（"我是否第一？"）
        let isSelfLeading = false;
        setRanking((prev) => {
          const next = prev.filter((e) => e.userId !== b.userId);
          next.push({
            userId: b.userId,
            price: b.currentPrice,
            ts: Date.now(),
          });
          // 排序：price desc, ts asc（同价先到优先）
          next.sort((a, b2) => {
            const pa = Number(a.price);
            const pb = Number(b2.price);
            if (pb !== pa) return pb - pa;
            return a.ts - b2.ts;
          });
          if (currentUserId != null && next[0]?.userId === currentUserId) {
            isSelfLeading = true;
          }
          return next;
        });

        // 4. 反馈层
        // 4a. 本人出价且更新后我排名第一 -> "领先！"
        if (currentUserId != null && b.userId === currentUserId && isSelfLeading) {
          audioManager.play('bid');
          setShowLeading(true);
          window.setTimeout(() => setShowLeading(false), TOAST_VISIBLE_MS);
        }
        // 4b. 我原本是第一名，被反超 -> "被超越！" + 振动
        else if (
          currentUserId != null &&
          b.userId !== currentUserId &&
          b.previousLeaderId === currentUserId
        ) {
          audioManager.play('outbid');
          setShowOutbid(true);
          window.setTimeout(() => setShowOutbid(false), TOAST_VISIBLE_MS);
          if (typeof navigator !== 'undefined' && typeof navigator.vibrate === 'function') {
            try {
              navigator.vibrate(200);
            } catch {
              // ignore — 部分浏览器在权限受限或不支持时会抛
            }
          }
        }
      },
      onExtend: (e: ExtendMessage) => {
        if (e.newEndTimeMs && e.newEndTimeMs > 0) {
          setEndTimeMs((prev) => {
            if (e.newEndTimeMs > prev) {
              setExtendSeconds(e.extendSeconds);
              setShowExtend(true);
              audioManager.play('extend');
              window.setTimeout(() => setShowExtend(false), BANNER_VISIBLE_MS);
            }
            return e.newEndTimeMs;
          });
        }
      },
      onTimer: (t: TimerMessage) => {
        // TIMER 是服务端周期 30s 的时钟同步消息；用它校正 endTimeMs。
        if (t.endTimeMs && t.endTimeMs > 0) {
          setEndTimeMs(t.endTimeMs);
        }
      },
      onFinished: (f: FinishedMessage) => {
        // 拍卖结束：UI 通过倒计时归零自然切换为"已结束"态。
        // 如果我是赢家，弹成交礼花
        if (currentUserId != null && f.winnerId === currentUserId) {
          audioManager.play('sold');
          setShowSold(true);
          window.setTimeout(() => setShowSold(false), CONFETTI_VISIBLE_MS);
        } else {
          // 拍卖结束（不论输赢）播放 win 提示音
          audioManager.play('win');
        }
      },
      onCancelled: () => {
        // 同上。
      },
      onWarning: () => {
        // 软警告（如余额不足）；UI 在 Task 4.5 引入 toast 时再处理。
      },
      onReListed: () => {
        // 流拍重拍：UI 后续给个"重新开拍"提示。
      },
      onPong: () => {
        /* 心跳；UI 不需要 */
      },
    },
  });

  const handleBid = (price: string) => {
    if (connectionStatus !== 'connected') return;
    // 第一次出价即视为用户手势，解锁 iOS 音频
    if (!audioUnlockedRef.current) {
      audioManager.unmuteOnUserGesture();
      audioUnlockedRef.current = true;
    }
    sendBid(price);
  };

  // 排序好的 top（保持 ranking 已是排序状态）
  const top = ranking;

  if (loadError) {
    return (
      <div style={{ padding: 16, color: '#c0392b' }}>
        加载拍卖失败：{loadError}
      </div>
    );
  }
  if (!auction) {
    return <div style={{ padding: 16, color: '#666' }}>加载中…</div>;
  }

  return (
    <div className="live-room-page" style={{ paddingBottom: 24 }}>
      <LiveStream url={auction.liveStreamUrl} />

      <header
        style={{
          padding: '12px 16px',
          borderBottom: '1px solid #eee',
        }}
      >
        <h1 style={{ margin: 0, fontSize: 18 }}>{auction.title}</h1>
        {auction.description && (
          <p style={{ margin: '4px 0 0', color: '#666', fontSize: 13 }}>
            {auction.description}
          </p>
        )}
        <div
          style={{
            marginTop: 6,
            fontSize: 12,
            color: connectionStatus === 'connected' ? '#27ae60' : '#999',
          }}
        >
          {connectionStatus === 'connected'
            ? '已连接'
            : connectionStatus === 'connecting'
              ? '连接中…'
              : connectionStatus === 'disconnected'
                ? '已断开（5s 后自动重连）'
                : '连接异常'}
        </div>
      </header>

      <CountdownTimer
        endTimeMs={endTimeMs}
        onVisibleRealign={() => {
          // 切回前台时不需要做额外事：useCountdown 内部的下一帧
          // 会用最新 `endTimeMs` 重算；TIMER 每 30s 也会覆盖。
        }}
      />

      <RankingPanel
        top={top}
        all={ranking}
        currentUserId={currentUserId}
      />

      <BiddingPanel
        auctionId={auctionId}
        currentPrice={currentPrice}
        increment={auction.rule.increment}
        maxPrice={auction.rule.maxPrice}
        disabled={connectionStatus !== 'connected'}
        onBid={handleBid}
      />

      {/* 反馈层（Task 4.5） */}
      <LeadingToast visible={showLeading} />
      <OutbidToast visible={showOutbid} />
      <ExtendBanner visible={showExtend} seconds={extendSeconds} />
      <SoldConfetti visible={showSold} />
    </div>
  );
}

export default LiveRoomPage;
