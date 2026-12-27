import http from "node:http";
import { timingSafeEqual } from "node:crypto";

const MAX_BODY_BYTES = 64 * 1024;
const SESSION_PATH = "/api/session";

function safeEqual(left, right) {
  const a = Buffer.from(left);
  const b = Buffer.from(right);
  return a.length === b.length && timingSafeEqual(a, b);
}

function sendJson(response, status, body) {
  const payload = Buffer.from(JSON.stringify(body));
  response.writeHead(status, {
    "content-type": "application/json; charset=utf-8",
    "content-length": payload.length,
    "cache-control": "no-store",
    "x-content-type-options": "nosniff"
  });
  response.end(payload);
}

async function readJson(request) {
  const chunks = [];
  let size = 0;
  for await (const chunk of request) {
    size += chunk.length;
    if (size > MAX_BODY_BYTES) {
      const error = new Error("Request body too large");
      error.statusCode = 413;
      throw error;
    }
    chunks.push(chunk);
  }
  if (size === 0) {
    const error = new Error("Request body required");
    error.statusCode = 400;
    throw error;
  }
  try {
    return JSON.parse(Buffer.concat(chunks).toString("utf8"));
  } catch {
    const error = new Error("Invalid JSON");
    error.statusCode = 400;
    throw error;
  }
}

/** Authenticated server-side boundary for the public GPT-Live WebRTC SDP exchange. */
export function createBrokerServer({ brokerToken, createLiveSession, maxSessionsPerMinute = 10, now = Date.now }) {
  if (typeof brokerToken !== "string" || brokerToken.length < 32) {
    throw new Error("ZENITH_BROKER_TOKEN must contain at least 32 characters");
  }
  if (typeof createLiveSession !== "function") {
    throw new Error("createLiveSession callback is required");
  }

  if (!Number.isInteger(maxSessionsPerMinute) || maxSessionsPerMinute < 1 || maxSessionsPerMinute > 120) {
    throw new Error("maxSessionsPerMinute must be between 1 and 120");
  }
  let bucketStartedAt = now();
  let sessionsInBucket = 0;

  return http.createServer(async (request, response) => {
    if (request.method === "GET" && request.url === "/health") {
      return sendJson(response, 200, { status: "ok" });
    }
    if (request.method !== "POST" || request.url !== SESSION_PATH) {
      return sendJson(response, 404, { error: "Not found" });
    }

    const authorization = request.headers.authorization || "";
    const prefix = "Bearer ";
    const suppliedToken = authorization.startsWith(prefix) ? authorization.slice(prefix.length) : "";
    if (!suppliedToken || !safeEqual(suppliedToken, brokerToken)) {
      return sendJson(response, 401, { error: "Unauthorized" });
    }
    if (!String(request.headers["content-type"] || "").toLowerCase().startsWith("application/json")) {
      return sendJson(response, 415, { error: "Content-Type must be application/json" });
    }

    try {
      const body = await readJson(request);
      const sdp = body && body.sdp;
      if (typeof sdp !== "string" || !sdp.trim() || sdp.length > MAX_BODY_BYTES) {
        return sendJson(response, 400, { error: "A valid SDP offer is required" });
      }

      const currentTime = now();
      if (currentTime - bucketStartedAt >= 60_000 || currentTime < bucketStartedAt) {
        bucketStartedAt = currentTime;
        sessionsInBucket = 0;
      }
      if (sessionsInBucket >= maxSessionsPerMinute) {
        return sendJson(response, 429, { error: "Live session rate limit reached" });
      }
      sessionsInBucket += 1;

      const result = await createLiveSession({ sdp });
      const sessionId = result && result.session && result.session.id;
      const answerSdp = result && result.transport && result.transport.sdp;
      if (typeof sessionId !== "string" || !sessionId.trim() ||
          typeof answerSdp !== "string" || !answerSdp.startsWith("v=0")) {
        return sendJson(response, 502, { error: "Live provider returned an invalid answer" });
      }
      return sendJson(response, 201, {
        session: { id: sessionId },
        transport: { type: "webrtc", sdp: answerSdp }
      });
    } catch (error) {
      if (error && (error.statusCode === 400 || error.statusCode === 413)) {
        return sendJson(response, error.statusCode, { error: error.message });
      }
      // Never log or echo provider responses, API keys, SDP, or user content.
      return sendJson(response, 502, { error: "Live session creation failed" });
    }
  });
}
