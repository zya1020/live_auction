import ws from 'k6/ws';
import { check } from 'k6';
import http from 'k6/http';
import { Counter, Trend } from 'k6/metrics';

const bidLatency = new Trend('bid_latency_ms');
const bidSuccess = new Counter('bid_success');
const bidReject = new Counter('bid_reject');

export const options = {
  scenarios: {
    bidders: {
      executor: 'ramping-vus',
      stages: [
        { duration: '30s', target: 100 },
        { duration: '1m', target: 1000 },
        { duration: '30s', target: 0 },
      ],
    },
  },
  thresholds: {
    'bid_latency_ms': ['p(95)<200'],
    'bid_reject': ['count<100'],
  },
};

const WS_BASE = __ENV.WS_BASE || 'ws://localhost:8080/ws/auction';
const HTTP_BASE = __ENV.HTTP_BASE || 'http://localhost:8080';
const AUCTION_ID = __ENV.AUCTION_ID || '1';

export function setup() {
  // 注册一个压力专用用户池，循环使用（避免每个 VU 都注册）
  // 若手机号已存在则回退到 /api/user/login，setup 可重入
  const users = [];
  for (let i = 0; i < 200; i++) {
    const phone = `13800${String(i).padStart(6, '0')}`;
    const payload = JSON.stringify({ phone, nickname: `load-${i}` });
    const headers = { headers: { 'Content-Type': 'application/json' } };
    let res = http.post(`${HTTP_BASE}/api/user/register`, payload, headers);
    if (res.status !== 200) {
      // 退化为登录（已注册的用户）
      res = http.post(`${HTTP_BASE}/api/user/login`, payload, headers);
    }
    if (res.status === 200) {
      const body = JSON.parse(res.body);
      users.push({ userId: body.data.userId, token: body.data.token, phone });
    } else {
      console.warn(`setup: failed to provision user ${phone}: status=${res.status} body=${res.body}`);
    }
  }
  if (users.length === 0) {
    throw new Error('setup: no users could be provisioned; aborting test');
  }
  return { users };
}

export default function (data) {
  const user = data.users[__VU % data.users.length];
  const url = `${WS_BASE}?token=${user.token}`;

  // 用闭包变量保存出价发起时间（不能直接挂到 socket 上 — 它是 k6 的 host object）
  let bidSentAt = 0;

  ws.connect(url, null, (socket) => {
    socket.on('open', () => {
      // STOMP CONNECT 帧
      socket.send('CONNECT\naccept-version:1.2\nhost:localhost\n\n\x00');
    });

    let stompConnected = false;
    socket.on('message', (raw) => {
      const msg = raw.toString();
      if (msg.startsWith('CONNECTED') && !stompConnected) {
        stompConnected = true;
        // SUBSCRIBE + SEND bid
        socket.send(`SUBSCRIBE\nid:sub-0\ndestination:/user/queue/errors\n\n\x00`);
        socket.send(`SUBSCRIBE\nid:sub-1\ndestination:/topic/auction/${AUCTION_ID}\n\n\x00`);
        const t0 = Date.now();
        // 随机出价，覆盖常见区间（含 increment=10 的合规价格）
        const price = 1000 + Math.floor(Math.random() * 4000);
        socket.send(
          `SEND\ndestination:/app/auction/${AUCTION_ID}/bid\ncontent-type:application/json\n\n` +
          `{"price":${price}}\x00`
        );
        // 记录出价发起时间
        bidSentAt = t0;
      } else if (msg.startsWith('MESSAGE')) {
        // STOMP MESSAGE 帧: "MESSAGE\nheaders...\n\nbody\x00"
        // body 在第一个 "\n\n" 之后，末尾的 \x00 帧结束符保留
        const sep = msg.indexOf('\n\n');
        const body = sep >= 0 ? msg.substring(sep + 2).replace(/\x00$/, '') : msg;
        if (
          body.includes('"type":"BID"') ||
          body.includes('"type":"HIT_MAX"') ||
          body.includes('"type":"ERROR"') ||
          body.includes('"code":')
        ) {
          const t1 = Date.now();
          if (bidSentAt) bidLatency.add(t1 - bidSentAt);
          if (body.includes('"code":0') || body.includes('"type":"BID"') || body.includes('"type":"HIT_MAX"')) {
            bidSuccess.add(1);
          } else {
            bidReject.add(1);
          }
          socket.close();
        }
      }
    });

    socket.setTimeout(() => socket.close(), 8000);
  });
}
