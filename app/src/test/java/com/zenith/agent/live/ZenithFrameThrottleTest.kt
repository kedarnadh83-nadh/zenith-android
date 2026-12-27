package com.zenith.agent.live

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZenithFrameThrottleTest {
    @Test
    fun firstFrameIsAllowedAndIntervalIsEnforced() {
        val throttle = ZenithFrameThrottle(100L)
        assertTrue(throttle.shouldProcess(1_000L))
        assertFalse(throttle.shouldProcess(1_099L))
        assertTrue(throttle.shouldProcess(1_100L))
    }

    @Test
    fun resetAllowsImmediateFirstFrameOfNewSession() {
        val throttle = ZenithFrameThrottle(100L)
        assertTrue(throttle.shouldProcess(5_000L))
        assertFalse(throttle.shouldProcess(5_050L))
        throttle.reset()
        assertTrue(throttle.shouldProcess(5_050L))
    }

    @Test
    fun negativeAndBackwardsTimestampsAreRejected() {
        val throttle = ZenithFrameThrottle(100L)
        assertFalse(throttle.shouldProcess(-1L))
        assertTrue(throttle.shouldProcess(1_000L))
        assertFalse(throttle.shouldProcess(999L))
        assertTrue(throttle.shouldProcess(1_100L))
    }

    @Test(expected = IllegalArgumentException::class)
    fun intervalMustBePositive() {
        ZenithFrameThrottle(0L)
    }
}
