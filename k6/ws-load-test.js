import ws from 'k6/ws';

export const options = {
  vus: 1000,
  duration: '5m',
  thresholds: {
    'ws_session_duration': ['avg>60000'],
  },
};

const WS_BASE = __ENV.WS_BASE || 'ws://localhost:8080/ws/auction';
const TOKEN = __ENV.TOKEN || 'test-token';

export default function () {
  const url = `${WS_BASE}?token=${TOKEN}`;
  ws.connect(url, null, (socket) => {
    socket.on('open', () => {
      socket.send('CONNECT\naccept-version:1.2\nhost:localhost\n\n\x00');
      socket.send(`SUBSCRIBE\nid:sub-0\ndestination:/topic/auction/1\n\n\x00`);
    });
    socket.on('message', () => {});  // 静默接收
    socket.setTimeout(() => socket.close(), 30000);
  });
}
