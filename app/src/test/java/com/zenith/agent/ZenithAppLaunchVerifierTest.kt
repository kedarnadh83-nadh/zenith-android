package com.zenith.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZenithAppLaunchVerifierTest {

    @Test
    fun acceptsOnlyTheExactRequestedForegroundPackage() {
        assertTrue(
            ZenithAppLaunchVerifier.isExpectedPackage(
                "com.google.android.youtube",
                "com.google.android.youtube"
            )
        )
        assertFalse(
            ZenithAppLaunchVerifier.isExpectedPackage(
                "com.google.android.youtube",
                "com.android.launcher"
            )
        )
        assertFalse(
            ZenithAppLaunchVerifier.isExpectedPackage(
                null,
                "com.google.android.youtube"
            )
        )
        assertFalse(
            ZenithAppLaunchVerifier.isExpectedPackage(
                "com.google.android.youtube",
                ""
            )
        )
    }
}
