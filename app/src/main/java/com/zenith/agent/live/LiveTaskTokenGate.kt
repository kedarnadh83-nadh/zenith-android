package com.zenith.agent.live

/**
 * Identifies the currently valid delegated task. A completion from an older
 * task is ignored after a replacement or live-session shutdown.
 */
class LiveTaskTokenGate {
    private var generation: Long = 0L

    @Synchronized
    fun begin(): Long {
        if (generation == Long.MAX_VALUE) generation = 0L
        generation += 1L
        return generation
    }

    @Synchronized
    fun isCurrent(token: Long): Boolean = token > 0L && token == generation

    @Synchronized
    fun invalidate() {
        generation = if (generation == Long.MAX_VALUE) 0L else generation + 1L
    }
}
