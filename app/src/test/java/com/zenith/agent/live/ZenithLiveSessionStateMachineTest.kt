package com.zenith.agent.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZenithLiveSessionStateMachineTest {

    @Test
    fun followsPermissionConnectionAndStopLifecycle() {
        val machine = ZenithLiveSessionStateMachine()
        assertTrue(machine.requestScreenPermission())
        assertEquals(LiveSessionPhase.REQUESTING_SCREEN_PERMISSION, machine.snapshot().phase)
        assertTrue(machine.permissionGranted())
        assertTrue(machine.connecting())
        assertTrue(machine.connected("session-1"))
        assertEquals(LiveSessionPhase.ACTIVE, machine.snapshot().phase)
        assertEquals("session-1", machine.snapshot().sessionId)
        assertTrue(machine.requestStop())
        assertEquals(LiveSessionPhase.STOPPING, machine.snapshot().phase)
        machine.stopped()
        assertEquals(LiveSessionPhase.IDLE, machine.snapshot().phase)
    }

    @Test
    fun rejectsInvalidOrOverlappingTransitions() {
        val machine = ZenithLiveSessionStateMachine()
        assertFalse(machine.permissionGranted())
        assertTrue(machine.requestScreenPermission())
        assertFalse(machine.requestScreenPermission())
        assertFalse(machine.connected("unexpected"))
        assertTrue(machine.permissionGranted())
        assertFalse(machine.connected(" "))
    }

    @Test
    fun canRecoverAfterConnectionInterruptionWithoutStartingAnotherSession() {
        val machine = ZenithLiveSessionStateMachine()
        machine.requestScreenPermission()
        machine.permissionGranted()
        machine.connecting()
        machine.connected("s")
        assertTrue(machine.connectionLost())
        assertEquals(LiveSessionPhase.RECONNECTING, machine.snapshot().phase)
        assertTrue(machine.connecting())
        assertTrue(machine.connected("s"))
        assertEquals(LiveSessionPhase.ACTIVE, machine.snapshot().phase)
    }

    @Test
    fun failureIsBoundedAndCanBeRestarted() {
        val machine = ZenithLiveSessionStateMachine()
        machine.requestScreenPermission()
        machine.failed("x".repeat(300))
        assertEquals(120, machine.snapshot().message.length)
        assertEquals(LiveSessionPhase.FAILED, machine.snapshot().phase)
        assertTrue(machine.requestScreenPermission())
    }
}
