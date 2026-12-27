package com.zenith.agent.live

/**
 * Explicit lifecycle for a user-started live screen/audio session.
 * This state machine is platform-neutral and can be unit-tested on the JVM.
 */
enum class LiveSessionPhase {
    IDLE,
    REQUESTING_SCREEN_PERMISSION,
    STARTING,
    CONNECTING,
    ACTIVE,
    RECONNECTING,
    STOPPING,
    FAILED
}

data class LiveSessionSnapshot(
    val phase: LiveSessionPhase = LiveSessionPhase.IDLE,
    val message: String = "",
    val sessionId: String? = null
) {
    val isRunning: Boolean
        get() = phase in setOf(
            LiveSessionPhase.STARTING,
            LiveSessionPhase.CONNECTING,
            LiveSessionPhase.ACTIVE,
            LiveSessionPhase.RECONNECTING,
            LiveSessionPhase.STOPPING
        )
}

/**
 * Serializes lifecycle transitions so UI, projection and transport callbacks
 * cannot independently start overlapping live sessions.
 */
class ZenithLiveSessionStateMachine {
    @Volatile
    private var current = LiveSessionSnapshot()

    @Synchronized
    fun snapshot(): LiveSessionSnapshot = current

    @Synchronized
    fun requestScreenPermission(): Boolean {
        if (current.phase != LiveSessionPhase.IDLE && current.phase != LiveSessionPhase.FAILED) {
            return false
        }
        current = LiveSessionSnapshot(
            phase = LiveSessionPhase.REQUESTING_SCREEN_PERMISSION,
            message = "Waiting for screen-sharing permission"
        )
        return true
    }

    @Synchronized
    fun permissionGranted(): Boolean = transition(
        allowedFrom = setOf(LiveSessionPhase.REQUESTING_SCREEN_PERMISSION),
        next = LiveSessionPhase.STARTING,
        message = "Preparing live session"
    )

    @Synchronized
    fun connecting(): Boolean = transition(
        allowedFrom = setOf(LiveSessionPhase.STARTING, LiveSessionPhase.RECONNECTING),
        next = LiveSessionPhase.CONNECTING,
        message = "Connecting"
    )

    @Synchronized
    fun connected(sessionId: String): Boolean {
        val id = sessionId.trim()
        if (id.isEmpty() || id.length > 256) return false
        if (current.phase != LiveSessionPhase.CONNECTING) return false
        current = LiveSessionSnapshot(LiveSessionPhase.ACTIVE, "Live session active", id)
        return true
    }

    @Synchronized
    fun connectionLost(): Boolean = transition(
        allowedFrom = setOf(LiveSessionPhase.ACTIVE, LiveSessionPhase.CONNECTING),
        next = LiveSessionPhase.RECONNECTING,
        message = "Connection interrupted"
    )

    @Synchronized
    fun requestStop(): Boolean {
        if (!current.isRunning || current.phase == LiveSessionPhase.STOPPING) return false
        current = current.copy(phase = LiveSessionPhase.STOPPING, message = "Stopping live session")
        return true
    }

    @Synchronized
    fun stopped() {
        current = LiveSessionSnapshot()
    }

    @Synchronized
    fun failed(reason: String) {
        val safeReason = reason.trim().take(120).ifEmpty { "Live session failed" }
        current = LiveSessionSnapshot(LiveSessionPhase.FAILED, safeReason)
    }

    private fun transition(
        allowedFrom: Set<LiveSessionPhase>,
        next: LiveSessionPhase,
        message: String
    ): Boolean {
        if (current.phase !in allowedFrom) return false
        current = current.copy(phase = next, message = message)
        return true
    }
}
