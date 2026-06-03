/**
 * WebSocket message contracts (design §7.2).
 *
 * <p>The backend broadcasts JSON envelopes onto {@code /topic/auction/{id}} via
 * Redis Pub/Sub → STOMP. Every envelope carries a {@code type} discriminator
 * at the top level (matching the Java DTOs in
 * {@code com.auction.auctionbackend.domain.bid.BidBroadcast} and
 * {@code com.auction.auctionbackend.ws.dto.TimerMessage}). The eight
 * discriminators are:
 *
 * <ul>
 *   <li>{@code BID}       — new bid (price update + previous-leader info, design §8.1)</li>
 *   <li>{@code EXTEND}    — auction end-time pushed back (design decision 3)</li>
 *   <li>{@code WARNING}   — soft warning (e.g. balance low, nearing limit)</li>
 *   <li>{@code FINISHED}  — auction ended; winner is the current leader</li>
 *   <li>{@code CANCELLED} — host cancelled the auction (unfreezes all bids)</li>
 *   <li>{@code RE_LISTED} — failed settlement; auction is back to ACTIVE</li>
 *   <li>{@code TIMER}     — periodic 30 s clock-sync, design decision 5</li>
 *   <li>{@code PONG}      — heartbeat reply</li>
 * </ul>
 *
 * <p>Not all of these are produced by the current backend tasks (2.1 – 2.6);
 * the type guards and discriminated union here are the contract front-end
 * code can rely on once the remaining server-side broadcasters ship.
 */

// ---------- Discriminator -------------------------------------------------

export type WsMessageType =
  | 'BID'
  | 'EXTEND'
  | 'WARNING'
  | 'FINISHED'
  | 'CANCELLED'
  | 'RE_LISTED'
  | 'TIMER'
  | 'PONG';

// ---------- Per-type payloads --------------------------------------------

/** New bid broadcast (server {@code BidBroadcast}). */
export interface BidBroadcast {
  type: 'BID';
  auctionId: number;
  /** Server-side bid id, useful for de-duplicating echoed events. */
  bidId: number;
  /** User that placed the bid. NEVER trust this on the client for authz. */
  userId: number;
  /** Decimal string; frontend keeps BigInt/string for precision. */
  price: string;
  /** The user the current bid displaced (decision 6); {@code null} for the first bid. */
  previousLeaderId: number | null;
  /** Current auction price after the bid landed. */
  currentPrice: string;
  /** Possibly-extended end time (decision 3). */
  newEndTimeMs: number;
}

/** Auction end-time pushed back (decision 3). */
export interface ExtendMessage {
  type: 'EXTEND';
  auctionId: number;
  newEndTimeMs: number;
  /** How many seconds were added. */
  extendSeconds: number;
}

/** Soft warning to the user (e.g. balance low, near max-price). */
export interface WarningMessage {
  type: 'WARNING';
  auctionId: number;
  code: string;
  message: string;
}

/** Auction finished. {@code winnerId} may be {@code null} if no bids landed. */
export interface FinishedMessage {
  type: 'FINISHED';
  auctionId: number;
  winnerId: number | null;
  finalPrice: string | null;
  endedAtMs: number;
}

/** Host cancelled the auction; bids get unfrozen (Task 3.4). */
export interface CancelledMessage {
  type: 'CANCELLED';
  auctionId: number;
  reason: string;
  cancelledAtMs: number;
}

/** Failed settlement; auction is back to ACTIVE (Task 3.3). */
export interface ReListedMessage {
  type: 'RE_LISTED';
  auctionId: number;
  previousWinnerId: number | null;
  reListedAtMs: number;
}

/** Periodic 30 s server-clock sync (Task 2.5, decision 5). */
export interface TimerMessage {
  type: 'TIMER';
  auctionId: number;
  /** Server's {@code currentTimeMillis()} at broadcast time. */
  serverNowMs: number;
  /** Current end-time for the auction, may include a prior decision-3 extension. */
  endTimeMs: number;
}

/** Heartbeat reply. */
export interface PongMessage {
  type: 'PONG';
  /** Echoes the client timestamp so callers can compute RTT. */
  clientTs?: number;
  serverNowMs: number;
}

// ---------- Discriminated union ------------------------------------------

export type WsMessage =
  | BidBroadcast
  | ExtendMessage
  | WarningMessage
  | FinishedMessage
  | CancelledMessage
  | ReListedMessage
  | TimerMessage
  | PongMessage;

// ---------- Type guards ---------------------------------------------------

export function isBid(m: WsMessage): m is BidBroadcast {
  return m.type === 'BID';
}
export function isExtend(m: WsMessage): m is ExtendMessage {
  return m.type === 'EXTEND';
}
export function isWarning(m: WsMessage): m is WarningMessage {
  return m.type === 'WARNING';
}
export function isFinished(m: WsMessage): m is FinishedMessage {
  return m.type === 'FINISHED';
}
export function isCancelled(m: WsMessage): m is CancelledMessage {
  return m.type === 'CANCELLED';
}
export function isReListed(m: WsMessage): m is ReListedMessage {
  return m.type === 'RE_LISTED';
}
export function isTimer(m: WsMessage): m is TimerMessage {
  return m.type === 'TIMER';
}
export function isPong(m: WsMessage): m is PongMessage {
  return m.type === 'PONG';
}

// ---------- Outbound payload (bid request) -------------------------------

/**
 * Payload sent to {@code /app/auction/{id}/bid}. The server's
 * {@code BidController} reads only {@code price} (price is the
 * {@code @MessageMapping} body — userId comes from the authenticated
 * Principal, never the body).
 */
export interface BidRequest {
  price: string;
}
