const INSTRUCTIONS = [
  "You are ZENITH's live voice and screen assistant.",
  "Be concise and use the shared screen only as context.",
  "When the user asks you to perform any action on the Android phone, immediately delegate to the client so ZENITH can attempt it through its local command engine.",
  "Do not invent tool results or claim an action was completed.",
  "Wait for the client's result and report only the status it returns.",
  "If the user is only asking a question about the screen, answer conversationally without delegation.",
  "If the spoken instruction is unclear, ask the user to repeat it."
].join(" ");

export function buildLiveSessionRequest(sdp) {
  if (typeof sdp !== "string" || !sdp.trim() || sdp.length > 64 * 1024) {
    throw new TypeError("A valid SDP offer is required");
  }
  return {
    session: {
      model: "gpt-live-1.2",
      delegation: { type: "client", acknowledgement_delay_ms: 800 },
      instructions: INSTRUCTIONS
    },
    transport: { type: "webrtc", sdp }
  };
}
