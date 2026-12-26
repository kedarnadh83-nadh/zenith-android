package com.zenith.agent.core

/**
 * Runtime states shared by the voice, task, overlay and UI layers.
 * Keep status transitions in ZenithController rather than changing UI labels directly.
 */
enum class ZenithStatus {
    IDLE,
    LISTENING,
    THINKING,
    EXECUTING,
    VERIFYING,
    DONE,
    PAUSED,
    ERROR
}

data class ZenithState(
    val status: ZenithStatus = ZenithStatus.IDLE,
    val message: String = "",
    val activeTaskId: String? = null,
    val continuousListening: Boolean = true
)
