package com.zenith.agent.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Single source of truth for the current assistant state.
 * Android services and UI can observe this without depending on each other.
 */
class ZenithController {

    private val mutableState = MutableStateFlow(ZenithState())
    val state: StateFlow<ZenithState> = mutableState.asStateFlow()

    @Synchronized
    fun setStatus(status: ZenithStatus, message: String = "") {
        mutableState.value = mutableState.value.copy(
            status = status,
            message = message
        )
    }

    @Synchronized
    fun beginTask(taskId: String) {
        mutableState.value = mutableState.value.copy(
            status = ZenithStatus.THINKING,
            message = "",
            activeTaskId = taskId
        )
    }

    @Synchronized
    fun finishTask(message: String = "") {
        mutableState.value = mutableState.value.copy(
            status = ZenithStatus.DONE,
            message = message,
            activeTaskId = null
        )
    }

    @Synchronized
    fun setContinuousListening(enabled: Boolean) {
        mutableState.value = mutableState.value.copy(
            continuousListening = enabled
        )
    }

    @Synchronized
    fun reset() {
        mutableState.value = ZenithState(
            continuousListening = mutableState.value.continuousListening
        )
    }
}
