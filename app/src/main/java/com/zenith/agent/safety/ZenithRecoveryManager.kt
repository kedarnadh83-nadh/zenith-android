package com.zenith.agent.safety

/**
 * Bounded recovery policy for task execution.
 * It permits one fresh screen observation after a failed verification,
 * but never repeats the failed tap/type action automatically.
 */
class ZenithRecoveryManager(
    private val maxObservationRetries: Int = 1
) {
    private var observationRetries = 0
    private var consecutiveActionFailures = 0

    fun onActionVerified() {
        observationRetries = 0
        consecutiveActionFailures = 0
    }

    fun canRetryObservation(): Boolean {
        if (observationRetries >= maxObservationRetries) return false
        observationRetries += 1
        return true
    }

    fun onActionFailed(): Boolean {
        consecutiveActionFailures += 1
        return consecutiveActionFailures < 2
    }

    fun reset() {
        observationRetries = 0
        consecutiveActionFailures = 0
    }
}
