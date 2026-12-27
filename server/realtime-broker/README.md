# ZENITH GPT-Live broker

This optional server is the trusted signaling boundary for the public GPT-Live WebRTC API. The OpenAI project key stays in the server environment; it is never sent to the Android app.

## Requirements

- Node.js 22.6 or newer
- An OpenAI API project key with GPT-Live access
- A deployed HTTPS origin reachable by the Android phone
- A random broker token of at least 32 characters

**Cost and account note:** GPT-Live API use is billed separately from a ChatGPT subscription. An adult account owner must review API access, billing, and usage limits before any paid live session is enabled. Do not put API keys or broker tokens in Git, screenshots, or chat messages.

## Run

Set these environment variables on a trusted server:

- `OPENAI_API_KEY`: server-side project API key
- `ZENITH_BROKER_TOKEN`: a separate random bearer token shared with the app through its secure settings
- `PORT`: optional; defaults to 8787

Then run:

```sh
npm test
npm start
```

The service exposes:

- `GET /health` for a basic health check
- Authenticated `POST /api/session` for a JSON WebRTC SDP offer

The session route checks the bearer token and content type, limits request bodies, validates the SDP offer and provider answer, rate-limits session creation per process, and returns only the session ID and WebRTC SDP answer. Provider errors and response bodies are not echoed to the client.

## Android setup

1. Deploy this broker behind HTTPS. Do not expose the Node process directly to the public internet without a TLS reverse proxy or equivalent HTTPS hosting.
2. Set the server environment variables above. Keep the OpenAI project key only on the server.
3. In ZENITH, open settings with a long press on the central activation control.
4. Enter the exact HTTPS endpoint ending in `/api/session` and the matching broker token, then save.
5. Start **Start live AI session** and approve Android's screen-sharing and microphone prompts.

The Android app stores its broker token with Android Keystore-backed encryption. The live peer negotiates audio, an optional screen-video track, and the `oai-events` data channel. It waits for `session.started` before enabling microphone and screen media, and requests `session.close` on a normal stop when the data channel is still available.

## Current capability boundary

The broker configures GPT-Live **client delegation**. When GPT-Live delegates a phone-action request, the Android app assembles the user's transcript fragments up to the delegation timestamp and passes the resulting instruction into ZENITH's existing local command interpreter and planner. ZENITH returns a task status to GPT-Live through `session.commentary.append`.

This is a bounded integration, not unrestricted Skydive parity. The local engine still requires its configured AI endpoint/key for planner-driven tasks and an enabled Android Accessibility service. It applies its existing protected-screen checks, action allowlist, fresh target matching, and post-action verification. Unsupported actions are rejected or reported as incomplete. SMS remains a reviewable system draft; ZENITH does not send it. A task is not reported as complete unless the local engine reports its verified result.

The app does not yet have an end-to-end test against a deployed broker and real GPT-Live session. Transcript timing, delegation decisions, Android accessibility execution, and spoken result delivery must be verified on the target phone before relying on this feature.

The broker's in-process rate limit is not a distributed quota. For a multi-instance deployment, add shared rate limiting, per-device identity, monitoring, request-abuse controls, and provider-side usage limits. The bearer token is a personal-device gate, not a full multi-user identity system.

## Validation status

Repository CI runs the broker's Node tests and the Android unit-test/Debug APK build. A successful build does not replace deployment validation or a physical-device test. Verify broker TLS, API access, microphone routing, screen capture, audio playback, stop behavior, and session finalization on the target Android device before relying on live mode.
