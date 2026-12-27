import test from "node:test";
import assert from "node:assert/strict";
import { createBrokerServer } from "./src/server.js";

const TOKEN = "zenith-test-token-which-is-long-enough-123456";
const OFFER = "v=0\r\no=- 1 1 IN IP4 127.0.0.1\r\n";
const ANSWER = "v=0\r\no=- 2 2 IN IP4 127.0.0.1\r\n";

async function withServer(options, run) {
  const server = createBrokerServer(options);
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const address = server.address();
  try {
    await run("http://127.0.0.1:" + address.port);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
}

test("health endpoint is available without exposing configuration", async () => {
  await withServer({ brokerToken: TOKEN, createLiveSession: async () => { throw Error(); } }, async (base) => {
    const response = await fetch(base + "/health");
    assert.equal(response.status, 200);
    assert.deepEqual(await response.json(), { status: "ok" });
  });
});

test("session creation rejects missing or incorrect broker credentials", async () => {
  await withServer({ brokerToken: TOKEN, createLiveSession: async () => ({}) }, async (base) => {
    for (const authorization of [undefined, "Bearer wrong-token"]) {
      const headers = { "content-type": "application/json" };
      if (authorization) headers.authorization = authorization;
      const response = await fetch(base + "/api/session", {
        method: "POST", headers, body: JSON.stringify({ sdp: OFFER })
      });
      assert.equal(response.status, 401);
    }
  });
});

test("session creation validates content type and SDP", async () => {
  await withServer({ brokerToken: TOKEN, createLiveSession: async () => ({}) }, async (base) => {
    const headers = { authorization: "Bearer " + TOKEN };
    const wrongType = await fetch(base + "/api/session", {
      method: "POST", headers: { ...headers, "content-type": "text/plain" }, body: OFFER
    });
    assert.equal(wrongType.status, 415);

    const invalidSdp = await fetch(base + "/api/session", {
      method: "POST", headers: { ...headers, "content-type": "application/json" },
      body: JSON.stringify({ sdp: " " })
    });
    assert.equal(invalidSdp.status, 400);
  });
});

test("session creation rejects oversized request bodies", async () => {
  await withServer({ brokerToken: TOKEN, createLiveSession: async () => ({}) }, async (base) => {
    const response = await fetch(base + "/api/session", {
      method: "POST",
      headers: { authorization: "Bearer " + TOKEN, "content-type": "application/json" },
      body: JSON.stringify({ sdp: "x".repeat(70 * 1024) })
    });
    assert.equal(response.status, 413);
  });
});

test("valid SDP is exchanged and only expected answer fields are returned", async () => {
  let receivedOffer = "";
  await withServer({
    brokerToken: TOKEN,
    createLiveSession: async ({ sdp }) => {
      receivedOffer = sdp;
      return {
        session: { id: "live_session_test", secret: "must-not-leak" },
        transport: { type: "webrtc", sdp: ANSWER, extra: "must-not-leak" }
      };
    }
  }, async (base) => {
    const response = await fetch(base + "/api/session", {
      method: "POST",
      headers: { authorization: "Bearer " + TOKEN, "content-type": "application/json" },
      body: JSON.stringify({ sdp: OFFER })
    });
    assert.equal(response.status, 201);
    assert.equal(receivedOffer, OFFER);
    assert.deepEqual(await response.json(), {
      session: { id: "live_session_test" },
      transport: { type: "webrtc", sdp: ANSWER }
    });
  });
});

test("provider failures are sanitized", async () => {
  await withServer({
    brokerToken: TOKEN,
    createLiveSession: async () => { throw Error("private provider response and secret"); }
  }, async (base) => {
    const response = await fetch(base + "/api/session", {
      method: "POST",
      headers: { authorization: "Bearer " + TOKEN, "content-type": "application/json" },
      body: JSON.stringify({ sdp: OFFER })
    });
    assert.equal(response.status, 502);
    assert.deepEqual(await response.json(), { error: "Live session creation failed" });
  });
});

test("broker refuses weak startup tokens", () => {
  assert.throws(() => createBrokerServer({
    brokerToken: "short",
    createLiveSession: async () => ({})
  }), /at least 32 characters/);
});

test("session creation is rate limited to protect provider usage", async () => {
  let now = 1000;
  let calls = 0;
  await withServer({
    brokerToken: TOKEN,
    maxSessionsPerMinute: 1,
    now: () => now,
    createLiveSession: async () => {
      calls += 1;
      return { session: { id: "s1" }, transport: { sdp: ANSWER } };
    }
  }, async (base) => {
    const send = () => fetch(base + "/api/session", {
      method: "POST",
      headers: { authorization: "Bearer " + TOKEN, "content-type": "application/json" },
      body: JSON.stringify({ sdp: OFFER })
    });
    assert.equal((await send()).status, 201);
    assert.equal((await send()).status, 429);
    assert.equal(calls, 1);
    now += 60_000;
    assert.equal((await send()).status, 201);
    assert.equal(calls, 2);
  });
});

test("Live session request explicitly enables client delegation and truthful action reporting", async () => {
  const { buildLiveSessionRequest } = await import("./src/session-config.js");
  const request = buildLiveSessionRequest(OFFER);
  assert.deepEqual(request.transport, { type: "webrtc", sdp: OFFER });
  assert.equal(request.session.model, "gpt-live-1.2");
  assert.deepEqual(request.session.delegation, { type: "client", acknowledgement_delay_ms: 800 });
  assert.match(request.session.instructions, /delegate to the client/i);
  assert.match(request.session.instructions, /Do not invent tool results/i);
});
