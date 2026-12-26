package com.zenith.agent.safety

import com.zenith.agent.AgentAction

/**
 * Bounded recovery policy for task execution.
 * Failed actions are remembered so a re-plan cannot immediately issue the
 * exact same action again. Recovery never replays an action automatically.
 */
class ZenithRecoveryManager(
    private val maxObservationRetries: Int = 1,
    private val maxRememberedFailures: Int = 12
) {
    private var observationRetries = 0
    private var consecutiveActionFailures = 0
    private val failedActionKeys = LinkedHashSet<String>()

    fun onActionVerified() {
        observationRetries = 0
        consecutiveActionFailures = 0
    }

    fun canRetryObservation(): Boolean {
        if (observationRetries >= maxObservationRetries) return false
        observationRetries += 1
        return true
    }

    fun recordFailedAction(actionKey: String) {
        val key = actionKey.trim().take(240)
        if (key.isEmpty()) return
        failedActionKeys.add(key)
        while (failedActionKeys.size > maxRememberedFailures.coerceAtLeast(1)) {
            failedActionKeys.remove(failedActionKeys.first())
        }
    }

    fun wasActionPreviouslyFailed(actionKey: String): Boolean =
        actionKey.trim().take(240) in failedActionKeys

    fun onActionFailed(): Boolean {
        consecutiveActionFailures += 1
        return consecutiveActionFailures < 2
    }

    /**
     * Only navigation/observation actions may trigger a fresh AI plan after
     * execution succeeded but its result could not be verified. Input,
     * submission, taps, scrolling and media controls may have side effects.
     */
    fun canReplanAfterUnverified(action: AgentAction): Boolean = when (action) {
        is AgentAction.OpenApp,
        is AgentAction.OpenUrl,
        is AgentAction.OpenSettings,
        is AgentAction.OpenSystemPanel,
        AgentAction.ReadScreen,
        AgentAction.TakeScreenshot,
        is AgentAction.SpeakDeviceInfo -> true
        else -> false
    }

    fun reset() {
        observationRetries = 0
        consecutiveActionFailures = 0
        failedActionKeys.clear()
    }
}
