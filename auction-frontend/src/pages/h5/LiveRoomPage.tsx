import { useEffect, useMemo, useState } from 'react';
import { useParams } from 'react-router-dom';
import axios from 'axios';

import { useAuctionRoom } from '../../hooks/useAuctionRoom';
import type { BidBroadcast, TimerMessage } from '../../ws/messageTypes';
import { BiddingPanel } from './BiddingPanel';
import { CountdownTimer } from './CountdownTimer';
import { LiveStream } from './LiveStream';
import { RankingPanel, type BidEntry } from './RankingPanel';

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
 *
 * 设计取舍：
 * - 不在组件里直接解析 `auth_token` 拿 currentUserId；上层有 store 时再注入。
 *   目前没 store，所以"我的排名"显示 "未上榜"，UI 仍能跑通。
 * - `currentPrice` 优先用 STOMP 推过来的实时价（精度最高），fallback 到
 *   `auction.startPrice`（首屏无 BID 时）。
 * - `endTimeMs`：本组件用 ISO 字符串解析得到首屏 endTimeMs；随后由 TIMER
 *   消息和 BID 消息的 `newEndTimeMs` 持续校正。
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

export function LiveRoomPage() {
  const { id } = useParams<{ id: string }>();
  const auctionId = id ?? '';

  const [auction, setAuction] = useState<AuctionDetail | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);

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
        // 2. 更新 endTimeMs（如果服务端有延长）
        if (b.newEndTimeMs && b.newEndTimeMs > 0) {
          setEndTimeMs(b.newEndTimeMs);
        }
        // 3. 更新排名（同 userId 后到的覆盖前面的）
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
          return next;
        });
      },
      onExtend: (e) => {
        if (e.newEndTimeMs && e.newEndTimeMs > 0) {
          setEndTimeMs(e.newEndTimeMs);
        }
      },
      onTimer: (t: TimerMessage) => {
        // TIMER 是服务端周期 30s 的时钟同步消息；用它校正 endTimeMs。
        if (t.endTimeMs && t.endTimeMs > 0) {
          setEndTimeMs(t.endTimeMs);
        }
      },
      onFinished: () => {
        // 拍卖结束：UI 通过倒计时归零自然切换为"已结束"态。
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
        // currentUserId 暂无，等 auth store 上线再传入
        currentUserId={null}
      />

      <BiddingPanel
        auctionId={auctionId}
        currentPrice={currentPrice}
        increment={auction.rule.increment}
        maxPrice={auction.rule.maxPrice}
        disabled={connectionStatus !== 'connected'}
        onBid={handleBid}
      />
    </div>
  );
}

export default LiveRoomPage;
