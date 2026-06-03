import { useEffect, useMemo, useRef, useState } from 'react';

import {
  AuctionRoomConnection,
  type ConnectionStatus,
  type Handlers,
} from '../ws/AuctionRoomConnection';
import type {
  BidBroadcast,
  CancelledMessage,
  ExtendMessage,
  FinishedMessage,
  PongMessage,
  ReListedMessage,
  TimerMessage,
  WarningMessage,
} from '../ws/messageTypes';

/**
 * useAuctionRoom — 拍卖房间 STOMP 连接的 React Hook 封装
 *
 * 职责：
 * 1. 在挂载时创建 `AuctionRoomConnection` 并 `connect`，
 *    在卸载时 `disconnect`，避免内存泄漏。
 * 2. 把每种消息类型透传给调用方提供的回调。
 * 3. 暴露 `connectionStatus` / `sendBid` 给 UI 使用。
 *
 * 自动重连：底层 `@stomp/stompjs` Client 已配 5s `reconnectDelay`，
 * 短暂断网后会自动重连并重新订阅（AuctionRoomConnection 内部
 * `onConnect` 会调用 `subscribe`），本 Hook 不需要额外处理。
 *
 * Token：当前尚未接入统一 auth store，所以从 localStorage 取
 * `auth_token`；没有 token 时传空串（后端会拒，但前端不至于崩溃）。
 */
export interface UseAuctionRoomOptions {
  auctionId: string;
  handlers: Handlers;
  /**
   * 提供 JWT；不传则尝试 `localStorage.auth_token`。
   * 没有 token 也能建立连接（订阅 `/topic/auction/{id}` 公开广播），
   * 但 `sendBid` 会被服务器以 401 拒掉。
   */
  token?: string | null;
}

export interface UseAuctionRoomResult {
  connectionStatus: ConnectionStatus;
  /** 发送一次出价；价格传字符串以保 BigDecimal 精度。 */
  sendBid: (price: string | number) => void;
  /** 内部 connection 引用；一般用不到，预留用于测试。 */
  connection: AuctionRoomConnection | null;
}

export function useAuctionRoom(
  opts: UseAuctionRoomOptions,
): UseAuctionRoomResult {
  const { auctionId, handlers, token } = opts;
  const [connectionStatus, setConnectionStatus] =
    useState<ConnectionStatus>('connecting');

  // 把 handlers 包成 ref，避免 handlers 引用变化触发重连。
  const handlersRef = useRef<Handlers>(handlers);
  useEffect(() => {
    handlersRef.current = handlers;
  }, [handlers]);

  // 稳定 token：未传时回退 localStorage
  const resolvedToken = useMemo<string>(() => {
    if (token && token.length > 0) return token;
    try {
      return localStorage.getItem('auth_token') ?? '';
    } catch {
      return '';
    }
  }, [token]);

  // 单例 connection：auctionId / token 变化才重建。
  const [conn, setConn] = useState<AuctionRoomConnection | null>(null);
  useEffect(() => {
    const next = new AuctionRoomConnection(resolvedToken, auctionId, {
      onBid: (b: BidBroadcast) => handlersRef.current.onBid(b),
      onExtend: (e: ExtendMessage) => handlersRef.current.onExtend(e),
      onWarning: (w: WarningMessage) => handlersRef.current.onWarning(w),
      onFinished: (f: FinishedMessage) => handlersRef.current.onFinished(f),
      onCancelled: (c: CancelledMessage) => handlersRef.current.onCancelled(c),
      onReListed: (r: ReListedMessage) => handlersRef.current.onReListed(r),
      onTimer: (t: TimerMessage) => handlersRef.current.onTimer(t),
      onPong: (p: PongMessage) => handlersRef.current.onPong(p),
      onAny: (raw) => handlersRef.current.onAny?.(raw),
      onStatus: (s) => {
        setConnectionStatus(s);
        handlersRef.current.onStatus?.(s);
      },
      onUnknown: (body) => handlersRef.current.onUnknown?.(body),
    });
    next.connect();
    setConn(next);
    return () => {
      next.disconnect();
    };
  }, [auctionId, resolvedToken]);

  return {
    connectionStatus,
    sendBid: (price) => conn?.sendBid(price),
    connection: conn,
  };
}

export default useAuctionRoom;
