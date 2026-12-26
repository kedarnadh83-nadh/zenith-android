package com.zenith.agent.safety

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZenithSafetyControllerTest {

    @Test
    fun protectedFinancialPackagesAreBlocked() {
        assertTrue(ZenithSafetyController.isProtectedPackage("com.phonepe.app"))
        assertTrue(ZenithSafetyController.isProtectedPackage("net.one97.paytm"))
        assertTrue(ZenithSafetyController.isProtectedPackage("com.example.mobilebanking"))
    }

    @Test
    fun ordinaryPackagesAreNotBlockedByDefault() {
        assertFalse(ZenithSafetyController.isProtectedPackage("com.google.android.youtube"))
        assertFalse(ZenithSafetyController.isProtectedPackage("com.example.notes"))
    }

    @Test
    fun sensitiveControlsAreDetected() {
        assertTrue(ZenithSafetyController.isSensitiveControl("Pay now"))
        assertTrue(ZenithSafetyController.isSensitiveControl("Delete account"))
        assertTrue(ZenithSafetyController.isSensitiveControl("Send message"))
        assertTrue(ZenithSafetyController.isSensitiveControl("Confirm purchase"))
    }

    @Test
    fun ordinaryControlsRemainAvailable() {
        assertFalse(ZenithSafetyController.isSensitiveControl("Open settings"))
        assertFalse(ZenithSafetyController.isSensitiveControl("Search videos"))
        assertFalse(ZenithSafetyController.isSensitiveControl("Play"))
    }

    @Test
    fun protectedAppLaunchIsPaused() {
        assertFalse(ZenithSafetyController.evaluateAppLaunch("com.phonepe.app").allowed)
        assertTrue(ZenithSafetyController.evaluateAppLaunch("com.google.android.youtube").allowed)
    }
}
