// Optional internet relay for BachelorBill. It only forwards already-encrypted messages between
// phones that joined the same group tag. It stores nothing and cannot read anything.
//   npm install && npm start      (put it behind TLS, e.g. Caddy/nginx/Cloudflare, and use wss://)
const { WebSocketServer } = require('ws');

const rooms = new Map(); // tag -> Set<ws>
const wss = new WebSocketServer({ port: process.env.PORT || 8080, maxPayload: 1 << 20 });

wss.on('connection', (ws) => {
  ws.tags = new Set();
  ws.alive = true;
  ws.on('pong', () => { ws.alive = true; });
  ws.on('message', (data) => {
    const text = data.toString();
    if (text.startsWith('join:')) {
      for (const tag of text.slice(5).split(',')) {
        if (!/^[0-9a-f]{8}$/.test(tag) || ws.tags.size >= 16) continue;
        ws.tags.add(tag);
        if (!rooms.has(tag)) rooms.set(tag, new Set());
        rooms.get(tag).add(ws);
      }
      return;
    }
    const tag = text.slice(0, text.indexOf('.'));
    if (!ws.tags.has(tag)) return;
    for (const peer of rooms.get(tag) || []) {
      if (peer !== ws && peer.readyState === 1) peer.send(text);
    }
  });
  ws.on('close', () => {
    for (const tag of ws.tags) {
      const room = rooms.get(tag);
      if (room) { room.delete(ws); if (room.size === 0) rooms.delete(tag); }
    }
  });
});

setInterval(() => {
  for (const ws of wss.clients) {
    if (!ws.alive) { ws.terminate(); continue; }
    ws.alive = false;
    ws.ping();
  }
}, 30000);

console.log('BachelorBill relay listening on', process.env.PORT || 8080);
