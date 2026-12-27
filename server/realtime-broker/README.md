# ZENITH GPT-Live broker

This optional server is the trusted signaling boundary for the public GPT-Live WebRTC API. The OpenAI project key stays in the server environment; it is never sent to the Android app.

## Requirements

- Node.js 22.6 or newer
- An OpenAI API project key with GPT-Live access
- A deployed HTTPS origin reachable by the Android phone
- A random broker token of at least 32 characters

**Cost and account note:** GPT-Live API use is billed separately from a ChatGPT subscription. Do not enable a paid live session unless the adult account owner has reviewed access, billing, and usage limits. The app does not start this service automatically.

## Run

Set these environment variables on a trusted server:

- OPENAI_API_KEY: server-side project API key
- ZENITH_BROKER_TOKEN: a separate random bearer token shared with the app through its secure settings
- PORT: optional; defaults to 8787

Then run npm test and npm start from this directory.

The service exposes GET /health and authenticated POST /api/session. The session route requires an Authorization Bearer token and a JSON SDP offer. It limits request bodies, validates the provider answer, and returns only the session ID and WebRTC SDP answer.

Do not expose this service without HTTPS, access controls, monitoring, and usage limits. The bearer token is a personal-device gate, not a full multi-user identity system.

## Android integration status

The Android app currently has user-consented screen capture and frame-processing foundations. The WebRTC peer, broker URL/token configuration, media-track bridge, and GPT-Live event handling still need to be connected and tested together. This broker alone does not make the in-app live session operational.
