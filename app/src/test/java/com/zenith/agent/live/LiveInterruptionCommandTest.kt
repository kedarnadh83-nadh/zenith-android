package com.zenith.agent.live

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveInterruptionCommandTest {
    @Test
    fun recognizesExplicitCancellationPhrases() {
        listOf(
            "stop",
            "STOP TASK",
            "cancel this task!",
            "stop it",
            "cancel that",
            "abort task",
            "don't continue"
        ).forEach { assertTrue("Expected cancellation: $it", LiveInterruptionCommand.isCancelInstruction(it)) }
    }

    @Test
    fun doesNotTreatOrdinaryCommandsAsCancellation() {
        listOf(
            "stop the music",
            "stop scrolling and open settings",
            "cancel my search and find weather",
            "please open YouTube",
            ""
        ).forEach { assertFalse("Unexpected cancellation: $it", LiveInterruptionCommand.isCancelInstruction(it)) }
    }

    @Test
    fun rejectsOversizedInput() {
        assertFalse(LiveInterruptionCommand.isCancelInstruction("stop ".repeat(300)))
    }
}
