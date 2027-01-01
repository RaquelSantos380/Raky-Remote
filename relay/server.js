import http from "node:http";
import { WebSocketServer, WebSocket } from "ws";

const PORT = Number(process.env.PORT || 10000);
const SUPABASE_URL = process.env.SUPABASE_URL || "https://wgtckgkblzkafifdyqng.supabase.co";
const SUPABASE_ANON_KEY = process.env.SUPABASE_ANON_KEY || "sb_publishable_fmR6JrUZI-nZgmqx5v_Niw_5zXqYRRs";
const rooms = new Map();

const server = http.createServer((req, res) => {
  if (req.url === "/healthz") { res.writeHead(200, { "content-type": "application/json" }); return res.end(JSON.stringify({ ok: true })); }
  res.writeHead(404); res.end("Not found");
});
const wss = new WebSocketServer({ noServer: true, maxPayload: 2 * 1024 * 1024 });

server.on("upgrade", (req, socket, head) => {
  if (!req.url?.startsWith("/relay")) { socket.destroy(); return; }
  wss.handleUpgrade(req, socket, head, ws => wss.emit("connection", ws));
});

async function identify(token) {
  const response = await fetch(SUPABASE_URL + "/auth/v1/user", {
    headers: { apikey: SUPABASE_ANON_KEY, authorization: "Bearer " + token }
  });
  if (!response.ok) throw new Error("Sessão inválida");
  const user = await response.json();
  if (!user?.id) throw new Error("Usuário inválido");
  return user.id;
}

wss.on("connection", ws => {
  let roomKey = null, role = null, authenticated = false;
  ws.on("message", async (data, isBinary) => {
    if (!authenticated) {
      if (isBinary) return ws.close(1008, "Autenticação necessária");
      try {
        const msg = JSON.parse(data.toString());
        if (msg.type !== "auth" || !["web", "android"].includes(msg.role) || typeof msg.token !== "string") throw new Error("Autenticação inválida");
        const uid = await identify(msg.token);
        role = msg.role; roomKey = uid;
        ws.deviceInfo = { version: String(msg.version || "desconhecida"), capture: !!msg.capture, accessibility: !!msg.accessibility, seenAt: new Date().toISOString() };
        let room = rooms.get(uid);
        if (!room) { room = new Set(); rooms.set(uid, room); }
        for (const peer of room) if (peer.role === role && peer.readyState === WebSocket.OPEN) peer.close(4001, "Nova sessão substituiu a anterior");
        ws.role = role; room.add(ws); authenticated = true;
        ws.send(JSON.stringify({ type: "ready", role }));
        if (role === "android") for (const peer of room) if (peer !== ws && peer.role === "web" && peer.readyState === WebSocket.OPEN) peer.send(JSON.stringify({ type: "device_status", online: true, ...ws.deviceInfo }));
        if (role === "web") {
          const android = [...room].find(peer => peer.role === "android" && peer.readyState === WebSocket.OPEN);
          ws.send(JSON.stringify({ type: "device_status", online: !!android, ...(android?.deviceInfo || {}) }));
        }
      } catch { ws.close(1008, "Não autorizado"); }
      return;
    }
    const room = rooms.get(roomKey);
    if (!room) return;
    if (isBinary) {
      if (role !== "android") return;
      for (const peer of room) if (peer !== ws && peer.role === "web" && peer.readyState === WebSocket.OPEN) peer.send(data, { binary: true });
      return;
    }
    let msg;
    try { msg = JSON.parse(data.toString()); } catch { return; }
    if (role === "android" && msg.type === "device_status") {
      ws.deviceInfo = { ...(ws.deviceInfo || {}), capture: !!msg.capture, accessibility: !!msg.accessibility, seenAt: new Date().toISOString() };
      for (const peer of room) if (peer !== ws && peer.role === "web" && peer.readyState === WebSocket.OPEN) peer.send(JSON.stringify({ type: "device_status", online: true, ...ws.deviceInfo }));
    }
    if (role === "web" && msg.type === "control") {
      for (const peer of room) if (peer !== ws && peer.role === "android" && peer.readyState === WebSocket.OPEN) peer.send(JSON.stringify(msg));
    }
  });
  ws.on("close", () => {
    if (!roomKey) return;
    const room = rooms.get(roomKey);
    if (room) {
      room.delete(ws);
      if (ws.role === "android") for (const peer of room) if (peer.role === "web" && peer.readyState === WebSocket.OPEN) peer.send(JSON.stringify({ type: "device_status", online: false, seenAt: ws.deviceInfo?.seenAt || new Date().toISOString(), version: ws.deviceInfo?.version || "desconhecida", capture: false, accessibility: ws.deviceInfo?.accessibility || false }));
      if (!room.size) rooms.delete(roomKey);
    }
  });
  ws.on("error", () => {});
});

server.listen(PORT, "0.0.0.0", () => console.log("Raky relay listening on " + PORT));
