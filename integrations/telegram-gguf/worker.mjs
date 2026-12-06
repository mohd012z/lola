// Staging-only gateway. No Telegram token, no paid AI bindings, no model execution.
const JOB_TTL = 15 * 60_000;
const RUN_TTL = 3 * 60_000;
const ID = /^[A-Za-z0-9_-]{1,80}$/;
const json = (value, status = 200) => Response.json(value, {status, headers: {"Cache-Control": "no-store"}});
function auth(req, secret) {
  if (typeof secret !== "string" || secret.length < 32) return false;
  const expected = "Bearer " + secret, actual = req.headers.get("Authorization") || "";
  if (actual.length !== expected.length) return false;
  let diff = 0;
  for (let i = 0; i < expected.length; i++) diff |= expected.charCodeAt(i) ^ actual.charCodeAt(i);
  return diff === 0;
}
export function parseJob(value) {
  if (!value || typeof value.job_id !== "string" || !ID.test(value.job_id) ||
      typeof value.prompt !== "string" || !value.prompt.trim() || value.prompt.length > 8000)
    throw new Error("invalid job");
  return {v: 1, type: "inference.request", job_id: value.job_id, prompt: value.prompt.trim()};
}
export function parseResult(raw) {
  if (typeof raw !== "string" || raw.length > 100000) throw new Error("invalid result");
  const v = JSON.parse(raw);
  if (v.v !== 1 || v.type !== "inference.result" || !ID.test(v.job_id) ||
      typeof v.job_id !== "string" || v.provider !== "local-gguf" ||
      !["ok", "error", "unavailable", "busy"].includes(v.status) ||
      typeof v.text !== "string" || v.text.length > 16000) throw new Error("invalid result");
  return {job_id: v.job_id, status: v.status, provider: v.provider, text: v.text};
}
export class GgufGateway {
  constructor(state, env) { this.state = state; this.env = env; }
  async fetch(req) {
    const path = new URL(req.url).pathname;
    const isDevice = path === "/device";
    if (!auth(req, isDevice ? this.env.DEVICE_SECRET : this.env.BOT_SECRET))
      return json({error: "unauthorized"}, 401);
    if (isDevice && req.method === "GET" && req.headers.get("Upgrade")?.toLowerCase() === "websocket") {
      if (this.state.getWebSockets().length) return json({error: "device already connected"}, 409);
      const pair = new WebSocketPair();
      const [client, server] = Object.values(pair);
      this.state.acceptWebSocket(server);
      return new Response(null, {status: 101, webSocket: client});
    }
    if (path === "/health" && req.method === "GET")
      return json({connected: this.state.getWebSockets().length > 0, provider: "local-gguf"});
    if (path === "/jobs" && req.method === "POST") {
      const len = Number(req.headers.get("Content-Length") || 0);
      if (len > 100000) return json({error: "request too large"}, 413);
      let job;
      try {
        const raw = await req.text();
        if (raw.length > 100000) throw new Error("too large");
        job = parseJob(JSON.parse(raw));
      } catch { return json({error: "invalid job"}, 400); }
      return this.state.blockConcurrencyWhile(async () => {
        await this.cleanup();
        const key = "job:" + job.job_id;
        const prior = await this.state.storage.get(key);
        if (prior) return json(prior, 200);
        const sockets = this.state.getWebSockets();
        if (!sockets.length) return json({error: "device offline"}, 503);
        const active = await this.state.storage.get("active");
        if (active) return json({error: "local engine busy"}, 409);
        const records = await this.state.storage.list({prefix: "job:", limit: 32});
        if (records.size >= 32) return json({error: "staging capacity reached"}, 429);
        const now = Date.now();
        const record = {job_id: job.job_id, status: "running", provider: "local-gguf",
          deadline: now + RUN_TTL, expires: now + JOB_TTL};
        await this.state.storage.put({[key]: record, active: job.job_id});
        await this.state.storage.setAlarm(now + RUN_TTL);
        try {
          sockets[0].serializeAttachment({job_id: job.job_id});
          sockets[0].send(JSON.stringify(job));
        }
        catch {
          await this.finish(job.job_id, "error", "Device disconnected");
          return json({error: "device offline"}, 503);
        }
        return json(record, 202);
      });
    }
    if (path.startsWith("/jobs/") && req.method === "GET") {
      const id = path.slice(6);
      if (!ID.test(id)) return json({error: "invalid job"}, 400);
      return this.state.blockConcurrencyWhile(async () => {
        await this.cleanup();
        const record = await this.state.storage.get("job:" + id);
        return record ? json(record) : json({error: "unknown or expired job"}, 404);
      });
    }
    return json({error: "not found"}, 404);
  }
  async finish(id, status, text) {
    const key = "job:" + id;
    const prior = await this.state.storage.get(key);
    if (!prior || prior.status !== "running" || await this.state.storage.get("active") !== id) return;
    await this.state.storage.put(key, {...prior, status, text});
    await this.state.storage.delete("active");
  }
  async webSocketMessage(ws, raw) {
    let result;
    try { result = parseResult(raw); } catch { ws.close(1008, "Invalid result"); return; }
    await this.state.blockConcurrencyWhile(async () => {
      await this.cleanup();
      if (ws.deserializeAttachment()?.job_id !== result.job_id) return;
      await this.finish(result.job_id, result.status, result.text);
    });
  }
  async webSocketClose(ws, code, reason) {
    await this.state.blockConcurrencyWhile(async () => {
      const id = ws.deserializeAttachment()?.job_id;
      if (id) await this.finish(id, "error", "Device disconnected");
    });
    try { ws.close(code, reason); } catch {}
  }
  async webSocketError(ws) {
    await this.webSocketClose(ws, 1011, "Device disconnected");
  }
  async cleanup() {
    const now = Date.now();
    const active = await this.state.storage.get("active");
    if (active) {
      const record = await this.state.storage.get("job:" + active);
      if (!record || record.status !== "running") await this.state.storage.delete("active");
      else if (record.deadline <= now) await this.finish(active, "error", "Local inference timed out");
    }
    const records = await this.state.storage.list({prefix: "job:", limit: 32});
    let next = Infinity;
    for (const [key, record] of records) {
      if (record.expires <= now) await this.state.storage.delete(key);
      else next = Math.min(next, record.expires, record.status === "running" ? record.deadline : Infinity);
    }
    if (next < Infinity) await this.state.storage.setAlarm(next);
  }
  async alarm() { await this.state.blockConcurrencyWhile(() => this.cleanup()); }
}
export default {
  fetch(req, env) {
    return env.BRIDGE.get(env.BRIDGE.idFromName("owner-staging")).fetch(req);
  }
};
