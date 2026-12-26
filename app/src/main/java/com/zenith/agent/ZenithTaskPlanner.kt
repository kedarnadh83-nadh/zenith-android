package com.zenith.agent

/**
 * Builds a compact, bounded progress summary for the next AI planning step.
 * ZENITH still observes the live screen before every action; this history is
 * guidance, not proof that an action succeeded.
 */
class ZenithTaskPlanner(
    private val maxCompletedActions: Int = 8,
    private val maxDescriptionLength: Int = 120
) {
    private val completedActions = ArrayDeque<String>()

    @Synchronized
    fun recordVerifiedAction(action: AgentAction) {
        val description = describe(action).take(maxDescriptionLength)
        if (description.isBlank() || action is AgentAction.Done) return
        completedActions.addLast(description)
        while (completedActions.size > maxCompletedActions) {
            completedActions.removeFirst()
        }
    }

    @Synchronized
    fun planningContext(goal: String, remainingSteps: Int): String {
        val history = completedActions.toList()
        return buildString {
            append("Task objective: ")
            append(goal.trim().take(maxDescriptionLength))
            append("\nVerified actions completed: ")
            if (history.isEmpty()) {
                append("none")
            } else {
                append("\n")
                history.forEachIndexed { index, item ->
                    append(index + 1)
                    append(". ")
                    append(item)
                    append("\n")
                }
            }
            append("Remaining action budget: ")
            append(remainingSteps.coerceAtLeast(0))
            append("\nPlanning rule: use the live screen as the source of truth; ")
            append("do not repeat a verified action unless the current screen shows it is necessary. ")
            append("Choose only the next safe action, then wait for verification.")
        }
    }

    @Synchronized
    fun clear() {
        completedActions.clear()
    }

    private fun describe(action: AgentAction): String = when (action) {
        is AgentAction.Tap -> "Tapped visible control ID ${action.id}"
        is AgentAction.Type -> "Entered text into visible field ID ${action.id}"
        is AgentAction.Scroll -> "Scrolled ${action.direction}"
        is AgentAction.OpenApp -> "Opened app ${action.appName}"
        is AgentAction.OpenUrl -> "Opened website ${action.url.take(100)}"
        is AgentAction.OpenSettings -> "Opened Android ${action.section} settings"
        is AgentAction.OpenSystemPanel -> "Opened Android ${action.panel} panel"
        is AgentAction.AdjustVolume -> "Adjusted media volume: ${action.command}"
        is AgentAction.MediaControl -> "Controlled media playback: ${action.command}"
        AgentAction.ReadScreen -> "Read visible screen text aloud"
        AgentAction.TakeScreenshot -> "Captured a system screenshot"
        is AgentAction.SpeakDeviceInfo -> "Spoke local device information: ${action.kind}"
        AgentAction.Back -> "Navigated back"
        AgentAction.Home -> "Navigated to Home"
        AgentAction.Submit -> "Submitted the focused text field"
        is AgentAction.TypeFocused -> "Dictated text into the focused field"
        is AgentAction.Search -> "Searched for ${action.query.take(60)}"
        is AgentAction.SearchInApp -> "Searched ${action.appName} for ${action.query.take(60)}"
        is AgentAction.ComposeSms -> "Prepared an SMS draft for ${action.phoneNumber}"
        is AgentAction.ComposeSmsToContact -> "Opened contact picker for ${action.contactName}"
        is AgentAction.Done -> "Task marked complete"
    }
}
