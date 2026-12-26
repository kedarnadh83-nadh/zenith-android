package com.zenith.agent.safety

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZenithSafetyAndRecoveryTest {

    @Test
    fun blocksKnownFinancialAppPackages() {
        assertTrue(ZenithSafetyController.isProtectedPackage("com.phonepe.app"))
        assertTrue(ZenithSafetyController.isProtectedPackage("com.google.android.apps.walletnfcrel"))
        assertFalse(ZenithSafetyController.isProtectedPackage("com.example.notes"))
    }

    @Test
    fun detectsSensitiveControlsButAllowsOrdinaryNavigation() {
        assertTrue(ZenithSafetyController.isSensitiveControl("Send"))
        assertTrue(ZenithSafetyController.isSensitiveControl("Confirm purchase"))
        assertTrue(ZenithSafetyController.isSensitiveControl("Delete account"))
        assertFalse(ZenithSafetyController.isSensitiveControl("Open settings"))
        assertFalse(ZenithSafetyController.isSensitiveControl("Search"))
    }

    @Test
    fun recoveryAllowsOnlyOneFreshObservationByDefault() {
        val recovery = ZenithRecoveryManager()
        assertTrue(recovery.canRetryObservation())
        assertFalse(recovery.canRetryObservation())
        recovery.onActionVerified()
        assertTrue(recovery.canRetryObservation())
    }

    @Test
    fun failedActionsAreNotApprovedForRepeatedRetries() {
        val recovery = ZenithRecoveryManager()
        assertTrue(recovery.onActionFailed())
        assertFalse(recovery.onActionFailed())
    }

    @Test
    fun resetClearsRecoveryCounters() {
        val recovery = ZenithRecoveryManager()
        assertTrue(recovery.canRetryObservation())
        recovery.reset()
        assertTrue(recovery.canRetryObservation())
    }
}
