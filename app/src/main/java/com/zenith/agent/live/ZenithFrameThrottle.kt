package com.zenith.agent.live

/**
 * Monotonic-time frame gate used to bound screen-capture encoding work.
 * The first frame is allowed; subsequent frames must respect the interval.
 */
class ZenithFrameThrottle(private val intervalMs: Long) {
    init {
        require(intervalMs > 0L) { "Frame interval must be positive" }
    }

    private var lastAcceptedAtMs: Long? = null

    @Synchronized
    fun shouldProcess(nowElapsedRealtimeMs: Long): Boolean {
        if (nowElapsedRealtimeMs < 0L) return false
        val previous = lastAcceptedAtMs
        if (previous != null) {
            if (nowElapsedRealtimeMs < previous) return false
            if (nowElapsedRealtimeMs - previous < intervalMs) return false
        }
        lastAcceptedAtMs = nowElapsedRealtimeMs
        return true
    }

    @Synchronized
    fun reset() {
        lastAcceptedAtMs = null
    }
}
