import { Client, type IMessage, type StompSubscription } from '@stomp/stompjs';

import { createStompClient } from './stompClient';
import {
  type BidBroadcast,
  type BidRequest,
  type CancelledMessage,
  type ExtendMessage,
  type FinishedMessage,
  type PongMessage,
  type ReListedMessage,
  type TimerMessage,
  type WarningMessage,
  type WsMessage,
  isBid,
  isCancelled,
  isExtend,
  isFinished,
  isPong,
  isReListed,
  isTimer,
  isWarning,
} from './messageTypes';

/**
 * Per-auction-room WebSocket facade.
 *
 * <p>Wraps a single STOMP {@link Client} that is:
 * <ol>
 *   <li>authenticated with the user's JWT (CONNECT {@code Authorization} header),</li>
 *   <li>subscribed to {@code /topic/auction/{auctionId}},</li>
 *   <li>dispatching incoming messages to the supplied {@link Handlers} by
 *       {@code data.type} discriminator.</li>
 * </ol>
 *
 * <p>Outbound: {@link sendBid} publishes to {@code /app/auction/{id}/bid}
 * which the server's {@code BidController} handles. Bids are intentionally
 * not type-checked client-side — the backend has the source of truth on the
 * current price, debounce, and wallet freeze.
 *
 * <p>Lifecycle: call {@link connect} when entering the room and
 * {@link disconnect} when leaving. The auto-reconnect on the underlying
 * client handles transient drops in between; the {@link Handlers.onStatus}
 * callback lets the UI reflect the connection state.
 */
export interface Handlers {
  onBid: (b: BidBroadcast) => void;
  onExtend: (e: ExtendMessage) => void;
  onWarning: (w: WarningMessage) => void;
  onFinished: (f: FinishedMessage) => void;
  onCancelled: (c: CancelledMessage) => void;
  onReListed: (r: ReListedMessage) => void;
  onTimer: (t: TimerMessage) => void;
  onPong: (p: PongMessage) => void;
  /** Fires on every WS message, after the per-type handler. */
  onAny?: (raw: WsMessage) => void;
  /** Connection-state transitions for UI indicators. */
  onStatus?: (status: ConnectionStatus) => void;
  /** Catch-all for un-parseable or unknown-type payloads. */
  onUnknown?: (rawBody: string) => void;
}

export type ConnectionStatus = 'connecting' | 'connected' | 'disconnected' | 'error';

/** WS endpoint path. Same host as the page so nginx / vite-dev proxies it. */
const WS_PATH = '/ws/auction';

/**
 * Build a fully-qualified WS URL relative to the current page origin.
 * Falls back to {@code ws://<host>:80} if {@code location} is missing (tests).
 */
function resolveWsUrl(path: string = WS_PATH): string {
  if (typeof location === 'undefined') {
    return `ws://localhost${path}`;
  }
  const proto = location.protocol === 'https:' ? 'wss:' : 'ws:';
  return `${proto}//${location.host}${path}`;
}

export class AuctionRoomConnection {
  private readonly client: Client;
  private readonly subscriptions: StompSubscription[] = [];
  private readonly handlers: Handlers;
  private readonly auctionId: string;

  constructor(token: string, auctionId: string, handlers: Handlers) {
    this.handlers = handlers;
    this.auctionId = auctionId;

    this.client = createStompClient({
      url: resolveWsUrl(),
      token,
      onConnect: () => {
        this.handlers.onStatus?.('connected');
        this.subscribe(this.auctionId);
      },
      onDisconnect: () => {
        this.handlers.onStatus?.('disconnected');
      },
      onError: (err) => {
        this.handlers.onStatus?.('error');
        // eslint-disable-next-line no-console
        console.error('[ws] error', err);
      },
    });
  }

  /** Open the underlying STOMP connection. Idempotent. */
  connect(): void {
    this.handlers.onStatus?.('connecting');
    this.client.activate();
  }

  /** Close the connection and drop all subscriptions. Idempotent. */
  disconnect(): void {
    this.subscriptions.splice(0).forEach((s) => {
      try {
        s.unsubscribe();
      } catch {
        // ignore — the underlying socket might already be gone
      }
    });
    try {
      this.client.deactivate();
    } catch {
      // ignore
    }
  }

  /**
   * Send a bid to {@code /app/auction/{id}/bid}. The server resolves
   * the userId from the authenticated Principal — we never put it on
   * the wire ourselves.
   */
  sendBid(price: string | number): void {
    const body: BidRequest = { price: String(price) };
    this.client.publish({
      destination: `/app/auction/${this.auctionId}/bid`,
      body: JSON.stringify(body),
    });
  }

  /** Subscribe to the auction room topic and wire the per-type dispatch. */
  private subscribe(auctionId: string): void {
    const sub = this.client.subscribe(
      `/topic/auction/${auctionId}`,
      (msg: IMessage) => this.dispatch(msg),
    );
    this.subscriptions.push(sub);
  }

  /**
   * Parse a frame body and fan it out to the matching handler.
   * Falls through to {@link Handlers.onUnknown} for anything we don't
   * recognise — keeps the client forward-compatible with new server-side
   * broadcast types that don't have handlers yet.
   */
  private dispatch(msg: IMessage): void {
    const body = msg.body;
    let parsed: WsMessage;
    try {
      parsed = JSON.parse(body) as WsMessage;
    } catch {
      this.handlers.onUnknown?.(body);
      return;
    }
    // The 8 discriminators; matches design §7.2. Unknown types land in
    // onUnknown so the UI can still log them.
    if (isBid(parsed)) {
      this.handlers.onBid(parsed);
    } else if (isExtend(parsed)) {
      this.handlers.onExtend(parsed);
    } else if (isWarning(parsed)) {
      this.handlers.onWarning(parsed);
    } else if (isFinished(parsed)) {
      this.handlers.onFinished(parsed);
    } else if (isCancelled(parsed)) {
      this.handlers.onCancelled(parsed);
    } else if (isReListed(parsed)) {
      this.handlers.onReListed(parsed);
    } else if (isTimer(parsed)) {
      this.handlers.onTimer(parsed);
    } else if (isPong(parsed)) {
      this.handlers.onPong(parsed);
    } else {
      this.handlers.onUnknown?.(body);
      return;
    }
    this.handlers.onAny?.(parsed);
  }
}
