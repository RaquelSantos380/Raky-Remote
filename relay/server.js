import http from "node:http";
import { WebSocketServer, WebSocket } from "ws";

const PORT = Number(process.env.PORT || 10000);
const SUPABASE_URL = process.env.SUPABASE_URL || "https://wgtckgkblzkafifdyqng.supabase.co";
const SUPABASE_ANON_KEY = process.env.SUPABASE_ANON_KEY || "sb_publishable_fmR6JrUZI-nZgmqx5v_Niw_5zXqYRRs";
const rooms = new Map();
const presence = new Map();

async function identify(token) {
  const response = await fetch(SUPABASE_URL + "/auth/v1/user", {
    headers: { apikey: SUPABASE_ANON_KEY, authorization: "Bearer " + token }
  });
  if (!response.ok) throw new Error("Sessão inválida (" + response.status + ")");
  const user = await response.json();
  if (!user?.id) throw new Error("Usuário inválido");
  return user.id;
}

const server = http.createServer(async (req, res) => {
  res.setHeader("Access-Control-Allow-Origin", "*");
  res.setHeader("Access-Control-Allow-Headers", "Authorization, Content-Type");
  res.setHeader("Access-Control-Allow-Methods", "GET, OPTIONS");
  if (req.method === "OPTIONS") { res.writeHead(204); return res.end(); }
  if (req.url === "/healthz") {
    res.writeHead(200, { "content-type": "application/json" });
    return res.end(JSON.stringify({ ok: true }));
  }
  if (req.url === "/presence" && req.method === "GET") {
    try {
      const token = String(req.headers.authorization || "").replace(/^Bearer\s+/i, "");
      if (!token) throw new Error("Sessão ausente");
      const uid = await identify(token);
      const current = presence.get(uid) || { online: false, version: "não informado", capture: false, accessibility: false };
      const stale = current.online && (!current.seenAt || Date.now() - Date.parse(current.seenAt) > 45000);
      const safe = stale ? { ...current, online: false, capture: false, diagnostic: current.diagnostic || { stage: "heartbeat", code: "HEARTBEAT_TIMEOUT", message: "O Android não envia heartbeat há mais de 45 segundos." } } : current;
      res.writeHead(200, { "content-type": "application/json", "cache-control": "no-store" });
      return res.end(JSON.stringify(safe));
    } catch (error) {
      res.writeHead(401, { "content-type": "application/json", "cache-control": "no-store" });
      return res.end(JSON.stringify({ online: false, code: "PRESENCE_AUTH_FAILED", message: error.message || "Não autorizado" }));
    }
  }
  res.writeHead(404); res.end("Not found");
});

const wss = new WebSocketServer({ noServer: true, maxPayload: 2 * 1024 * 1024 });
server.on("upgrade", (req, socket, head) => {
  if (!req.url?.startsWith("/relay")) { socket.destroy(); return; }
  wss.handleUpgrade(req, socket, head, ws => wss.emit("connection", ws));
});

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
        ws.deviceInfo = { version: String(msg.version || "desconhecida"), capture: !!msg.capture, accessibility: !!msg.accessibility, seenAt: new Date().toISOString(), diagnostic: null };
        let room = rooms.get(uid);
        if (!room) { room = new Set(); rooms.set(uid, room); }
        for (const peer of room) if (peer.role === role && peer.readyState === WebSocket.OPEN) peer.close(4001, "Nova sessão substituiu a anterior");
        ws.role = role; room.add(ws); authenticated = true;
        if (role === "android") presence.set(uid, { online: true, ...ws.deviceInfo });
        ws.send(JSON.stringify({ type: "ready", role }));
        if (role === "android") for (const peer of room) if (peer !== ws && peer.role === "web" && peer.readyState === WebSocket.OPEN) peer.send(JSON.stringify({ type: "device_status", online: true, ...ws.deviceInfo }));
        if (role === "web") {
          const android = [...room].find(peer => peer.role === "android" && peer.readyState === WebSocket.OPEN);
          ws.send(JSON.stringify({ type: "device_status", online: !!android, ...(android?.deviceInfo || presence.get(uid) || {}) }));
        }
      } catch (error) {
        ws.send(JSON.stringify({ type: "error", code: "RELAY_AUTH_FAILED", message: error.message || "Não autorizado" }));
        ws.close(1008, "Não autorizado");
      }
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
      presence.set(roomKey, { online: true, ...ws.deviceInfo });
      for (const peer of room) if (peer !== ws && peer.role === "web" && peer.readyState === WebSocket.OPEN) peer.send(JSON.stringify({ type: "device_status", online: true, ...ws.deviceInfo }));
    }
    if (role === "android" && msg.type === "diagnostic") {
      ws.deviceInfo = { ...(ws.deviceInfo || {}), diagnostic: { stage: String(msg.stage || "unknown"), code: String(msg.code || "ANDROID_ERROR"), message: String(msg.message || "Erro sem descrição").slice(0, 500), at: new Date().toISOString() }, seenAt: new Date().toISOString() };
      presence.set(roomKey, { online: true, ...ws.deviceInfo });
      for (const peer of room) if (peer !== ws && peer.role === "web" && peer.readyState === WebSocket.OPEN) peer.send(JSON.stringify({ type: "diagnostic", ...ws.deviceInfo.diagnostic }));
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
      if (ws.role === "android") {
        const replacementOnline = [...room].some(peer => peer.role === "android" && peer.readyState === WebSocket.OPEN);
        if (!replacementOnline) {
          const offline = { online: false, seenAt: new Date().toISOString(), version: ws.deviceInfo?.version || "desconhecida", capture: false, accessibility: ws.deviceInfo?.accessibility || false, diagnostic: ws.deviceInfo?.diagnostic || null };
          presence.set(roomKey, offline);
          for (const peer of room) if (peer.role === "web" && peer.readyState === WebSocket.OPEN) peer.send(JSON.stringify({ type: "device_status", ...offline }));
        }
      }
      if (!room.size) rooms.delete(roomKey);
    }
  });
  ws.on("error", () => {});
});

server.listen(PORT, "0.0.0.0", () => console.log("Raky relay listening on " + PORT));
