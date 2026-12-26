package com.zenith.agent.core

sealed interface ZenithEvent {
    data class VoiceCommandReceived(val text: String) : ZenithEvent
    data class TaskStarted(val taskId: String, val goal: String) : ZenithEvent
    data class ActionStarted(val action: String, val description: String) : ZenithEvent
    data class ActionFinished(val action: String, val succeeded: Boolean) : ZenithEvent
    data class TaskFinished(val taskId: String, val summary: String) : ZenithEvent
    data class RecoverableError(val message: String) : ZenithEvent
    data object StopRequested : ZenithEvent
}
