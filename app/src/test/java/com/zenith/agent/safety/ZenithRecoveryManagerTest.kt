package com.zenith.agent.safety

import com.zenith.agent.AgentAction

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZenithRecoveryManagerTest {

    @Test
    fun observationRetryIsBounded() {
        val recovery = ZenithRecoveryManager(maxObservationRetries = 1)
        assertTrue(recovery.canRetryObservation())
        assertFalse(recovery.canRetryObservation())
    }

    @Test
    fun verifiedActionResetsObservationRetryBudget() {
        val recovery = ZenithRecoveryManager(maxObservationRetries = 1)
        assertTrue(recovery.canRetryObservation())
        recovery.onActionVerified()
        assertTrue(recovery.canRetryObservation())
    }

    @Test
    fun resetRestoresRetryBudget() {
        val recovery = ZenithRecoveryManager(maxObservationRetries = 1)
        assertTrue(recovery.canRetryObservation())
        recovery.reset()
        assertTrue(recovery.canRetryObservation())
    }
}
