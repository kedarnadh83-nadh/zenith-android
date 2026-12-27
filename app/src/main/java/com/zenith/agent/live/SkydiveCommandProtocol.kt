package com.zenith.agent.live

/**
 * A minimal, defensive envelope for commands received from a live remote session.
 *
 * This class does not execute commands. Accepted commands must still be translated
 * into AgentAction and pass ZenithSafetyController plus the normal UI revalidation.
 */
data class SkydiveCommandEnvelope(
    val id: String,
    val type: String,
    val payload: String = "",
    val inputFrameTimestampMs: Long? = null
)

data class SkydiveCommandBatch(
    val sessionId: String,
    val sequence: Long,
    val commands: List<SkydiveCommandEnvelope>
)

sealed class ProtocolDecision {
    data class Accepted(val commands: List<SkydiveCommandEnvelope>) : ProtocolDecision()
    data class Rejected(val reason: String) : ProtocolDecision()
}

/**
 * Enforces session binding, ordered batches, bounded input and at-most-once
 * command IDs. It deliberately never retries or executes a rejected command.
 */
class SkydiveCommandProtocol(
    private val maxBatchSize: Int = 128,
    private val maxCommandIds: Int = 65_536,
    private val maxPayloadChars: Int = 8_192,
    private val maxFrameAgeMs: Long = 2_000L,
    private val futureClockToleranceMs: Long = 1_000L
) {
    private var activeSessionId: String? = null
    private var lastBatchSequence: Long? = null
    private val completedIds = LinkedHashSet<String>()

    private val supportedTypes = setOf(
        "computer.annotations.clear",
        "computer.click",
        "computer.drag",
        "computer.hangup",
        "computer.hold",
        "computer.hotkey",
        "computer.ink",
        "computer.label",
        "computer.move",
        "computer.press",
        "computer.release",
        "computer.scroll",
        "computer.sleep",
        "computer.stop",
        "computer.text"
    )

    @Synchronized
    fun beginSession(sessionId: String): Boolean {
        val normalized = sessionId.trim()
        if (normalized.isEmpty() || normalized.length > 256) return false
        activeSessionId = normalized
        lastBatchSequence = null
        completedIds.clear()
        return true
    }

    @Synchronized
    fun accept(
        batch: SkydiveCommandBatch,
        nowElapsedRealtimeMs: Long
    ): ProtocolDecision {
        val expectedSession = activeSessionId
            ?: return ProtocolDecision.Rejected("No active session")
        if (batch.sessionId != expectedSession) {
            return ProtocolDecision.Rejected("Session mismatch")
        }
        if (batch.sequence < 0L) {
            return ProtocolDecision.Rejected("Invalid batch sequence")
        }
        val previous = lastBatchSequence
        if (previous != null && batch.sequence != previous + 1L) {
            return ProtocolDecision.Rejected("Out-of-order batch")
        }
        if (batch.commands.size > maxBatchSize) {
            return ProtocolDecision.Rejected("Batch too large")
        }
        if (completedIds.size + batch.commands.size > maxCommandIds) {
            return ProtocolDecision.Rejected("Session command limit reached")
        }

        val idsInBatch = HashSet<String>()
        for (command in batch.commands) {
            val id = command.id.trim()
            if (id.isEmpty() || id.length > 256 || !idsInBatch.add(id) || id in completedIds) {
                return ProtocolDecision.Rejected("Duplicate or invalid command ID")
            }
            if (command.type !in supportedTypes) {
                return ProtocolDecision.Rejected("Unsupported command type")
            }
            if (command.payload.length > maxPayloadChars) {
                return ProtocolDecision.Rejected("Command payload too large")
            }
            val stamp = command.inputFrameTimestampMs
            if (stamp != null) {
                if (stamp < 0L || stamp > nowElapsedRealtimeMs + futureClockToleranceMs) {
                    return ProtocolDecision.Rejected("Invalid frame timestamp")
                }
                if (nowElapsedRealtimeMs - stamp > maxFrameAgeMs) {
                    return ProtocolDecision.Rejected("Stale screen context")
                }
            }
        }

        // Commit sequence and IDs only after the entire batch passes validation.
        lastBatchSequence = batch.sequence
        completedIds.addAll(idsInBatch)
        return ProtocolDecision.Accepted(batch.commands.toList())
    }

    @Synchronized
    fun endSession() {
        activeSessionId = null
        lastBatchSequence = null
        completedIds.clear()
    }
}
