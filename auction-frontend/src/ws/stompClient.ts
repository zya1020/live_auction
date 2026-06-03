import { Client, type IMessage, type StompSubscription } from '@stomp/stompjs';

/**
 * STOMP client factory for the auction backend.
 *
 * <p>Endpoint contract (plan Task 2.1, design §7.1):
 * <ul>
 *   <li>WS URL: {@code /ws/auction} (relative to the page origin so the same
 *       dev / staging / prod host routes correctly through nginx).</li>
 *   <li>Auth: a JWT is passed in the {@code Authorization} STOMP CONNECT header.
 *       The server's {@code WebSocketAuthInterceptor} parses it and stores the
 *       userId in the STOMP session — there is no token in the URL.</li>
 * </ul>
 *
 * <p>The returned {@link Client} is <b>not</b> activated. The caller decides
 * when to call {@code .activate()} (e.g. inside a {@code useEffect} or after
 * the user enters the room). Auto-reconnect is enabled (5 s) to ride out
 * transient WebSocket drops. Heartbeats are 10 s in each direction so the
 * broker's 60 s idle timeout won't fire.
 */
export interface StompConfig {
  /** Either absolute {@code ws://…} or a path like {@code /ws/auction}. */
  url: string;
  /** Bearer token to send in the CONNECT headers. */
  token: string;
  onConnect: () => void;
  onDisconnect: () => void;
  /** STOMP ERROR frame, transport error, or auth failure. */
  onError: (e: unknown) => void;
  /** Optional raw STOMP frame logger. */
  debug?: (msg: string) => void;
}

export function createStompClient(cfg: StompConfig): Client {
  const client = new Client({
    brokerURL: cfg.url,
    connectHeaders: {
      Authorization: `Bearer ${cfg.token}`,
    },
    // 5s auto-reconnect — covers the common case of network blips without
    // hammering the broker.
    reconnectDelay: 5000,
    // 10s incoming + outgoing heartbeats so the broker's idle timeout
    // (default 60s on spring-websocket) never fires while the user is
    // sitting in the room.
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
    onConnect: cfg.onConnect,
    onDisconnect: cfg.onDisconnect,
    onStompError: (frame) => {
      // STOMP ERROR frame — usually auth failure or server-side rejection.
      cfg.onError(frame);
    },
    onWebSocketClose: (evt) => {
      // Surface transport-level closes (network drop, server restart).
      cfg.onError(evt);
    },
    // Keep the typed subscription helper available to consumers.
    // (No-op assignment; the field exists on the Client class.)
    debug: cfg.debug,
  });
  return client;
}

/** Re-exported helpers so callers don't need a second import. */
export type { IMessage, StompSubscription };
