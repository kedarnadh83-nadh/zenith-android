import { createBrokerServer } from "./server.js";

const apiKey = process.env.OPENAI_API_KEY && process.env.OPENAI_API_KEY.trim();
const brokerToken = process.env.ZENITH_BROKER_TOKEN && process.env.ZENITH_BROKER_TOKEN.trim();
const port = Number.parseInt(process.env.PORT || "8787", 10);

if (!apiKey) throw new Error("OPENAI_API_KEY is required on the server");
if (!brokerToken || brokerToken.length < 32) {
  throw new Error("ZENITH_BROKER_TOKEN must be set to a random value of at least 32 characters");
}
if (!Number.isInteger(port) || port < 1 || port > 65535) {
  throw new Error("PORT must be a valid TCP port");
}

const server = createBrokerServer({
  brokerToken,
  createLiveSession: async ({ sdp }) => {
    const response = await fetch("https://api.openai.com/v1/live/sessions", {
      method: "POST",
      headers: {
        authorization: "Bearer " + apiKey,
        "content-type": "application/json"
      },
      body: JSON.stringify({
        session: {
          model: "gpt-live-1.2",
          delegation: { type: "client" },
          instructions: "You are ZENITH's live voice and screen assistant. Be concise and use the shared screen only as context. When the user asks you to perform any action on the Android phone, immediately delegate to the client so ZENITH can attempt it through its local command engine. Do not invent tool results or claim an action was completed. Wait for the client's result and report only the status it returns. If the user is only asking a question about the screen, answer conversationally without delegation. If the spoken instruction is unclear, ask the user to repeat it."
        },
        transport: { type: "webrtc", sdp }
      }),
      signal: AbortSignal.timeout(20000)
    });
    if (!response.ok) {
      await response.arrayBuffer().catch(() => {});
      throw new Error("Live provider rejected session creation");
    }
    return response.json();
  }
});

server.requestTimeout = 20000;
server.headersTimeout = 10000;
server.listen(port, "0.0.0.0", () => {
  process.stdout.write("ZENITH live broker listening on port " + port + "\n");
});

function shutdown() {
  server.close(() => process.exit(0));
  setTimeout(() => process.exit(1), 5000).unref();
}
process.on("SIGINT", shutdown);
process.on("SIGTERM", shutdown);
