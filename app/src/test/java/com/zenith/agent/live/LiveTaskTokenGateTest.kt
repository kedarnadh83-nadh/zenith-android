package com.zenith.agent.live

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTaskTokenGateTest {
    @Test
    fun newestTaskOwnsCompletion() {
        val gate = LiveTaskTokenGate()
        val first = gate.begin()
        val second = gate.begin()

        assertFalse(gate.isCurrent(first))
        assertTrue(gate.isCurrent(second))
    }

    @Test
    fun endingSessionInvalidatesPendingCompletion() {
        val gate = LiveTaskTokenGate()
        val task = gate.begin()

        gate.invalidate()

        assertFalse(gate.isCurrent(task))
    }

    @Test
    fun invalidationDoesNotPreventNextSessionTask() {
        val gate = LiveTaskTokenGate()
        val previous = gate.begin()
        gate.invalidate()
        val next = gate.begin()

        assertFalse(gate.isCurrent(previous))
        assertTrue(gate.isCurrent(next))
    }
}
