package com.zenith.agent.core

import java.util.UUID

enum class TaskStepStatus {
    PLANNED,
    RUNNING,
    SUCCEEDED,
    FAILED,
    BLOCKED
}

data class TaskStepRecord(
    val action: String,
    val description: String,
    val status: TaskStepStatus,
    val detail: String = ""
)

/**
 * Immutable snapshot of one user-requested task.
 * A new copy is produced when a step is recorded.
 */
data class TaskSession(
    val id: String = UUID.randomUUID().toString(),
    val goal: String,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val steps: List<TaskStepRecord> = emptyList(),
    val isComplete: Boolean = false
) {
    fun record(step: TaskStepRecord): TaskSession = copy(steps = steps + step)

    fun complete(): TaskSession = copy(isComplete = true)
}
