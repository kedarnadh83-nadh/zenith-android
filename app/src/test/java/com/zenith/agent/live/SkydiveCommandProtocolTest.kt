package com.zenith.agent.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkydiveCommandProtocolTest {

    @Test
    fun acceptsOnlyOrderedCommandsFromBoundSession() {
        val protocol = SkydiveCommandProtocol()
        assertTrue(protocol.beginSession("session-a"))

        val first = protocol.accept(
            SkydiveCommandBatch("session-a", 0, listOf(SkydiveCommandEnvelope("c1", "computer.click"))),
            nowElapsedRealtimeMs = 10_000L
        )
        assertTrue(first is ProtocolDecision.Accepted)

        val outOfOrder = protocol.accept(
            SkydiveCommandBatch("session-a", 2, listOf(SkydiveCommandEnvelope("c2", "computer.move"))),
            nowElapsedRealtimeMs = 10_010L
        )
        assertEquals(ProtocolDecision.Rejected("Out-of-order batch"), outOfOrder)

        val wrongSession = protocol.accept(
            SkydiveCommandBatch("session-b", 1, listOf(SkydiveCommandEnvelope("c3", "computer.click"))),
            nowElapsedRealtimeMs = 10_020L
        )
        assertEquals(ProtocolDecision.Rejected("Session mismatch"), wrongSession)
    }

    @Test
    fun rejectsDuplicateIdsAndUnsupportedCommands() {
        val protocol = SkydiveCommandProtocol()
        protocol.beginSession("s")

        val duplicate = protocol.accept(
            SkydiveCommandBatch("s", 0, listOf(
                SkydiveCommandEnvelope("same", "computer.click"),
                SkydiveCommandEnvelope("same", "computer.move")
            )),
            100L
        )
        assertEquals(ProtocolDecision.Rejected("Duplicate or invalid command ID"), duplicate)

        val unsupported = protocol.accept(
            SkydiveCommandBatch("s", 0, listOf(SkydiveCommandEnvelope("next", "computer.shell"))),
            100L
        )
        assertEquals(ProtocolDecision.Rejected("Unsupported command type"), unsupported)
    }

    @Test
    fun rejectsStaleOrFutureScreenContext() {
        val protocol = SkydiveCommandProtocol()
        protocol.beginSession("s")

        val stale = protocol.accept(
            SkydiveCommandBatch("s", 0, listOf(
                SkydiveCommandEnvelope("old", "computer.click", inputFrameTimestampMs = 7_000L)
            )),
            10_000L
        )
        assertEquals(ProtocolDecision.Rejected("Stale screen context"), stale)

        val future = protocol.accept(
            SkydiveCommandBatch("s", 0, listOf(
                SkydiveCommandEnvelope("future", "computer.click", inputFrameTimestampMs = 12_000L)
            )),
            10_000L
        )
        assertEquals(ProtocolDecision.Rejected("Invalid frame timestamp"), future)
    }

    @Test
    fun rejectedBatchDoesNotConsumeSequenceOrCommandIds() {
        val protocol = SkydiveCommandProtocol()
        protocol.beginSession("s")

        val rejected = protocol.accept(
            SkydiveCommandBatch("s", 0, listOf(SkydiveCommandEnvelope("id-1", "computer.unknown"))),
            500L
        )
        assertTrue(rejected is ProtocolDecision.Rejected)

        val accepted = protocol.accept(
            SkydiveCommandBatch("s", 0, listOf(SkydiveCommandEnvelope("id-1", "computer.click"))),
            500L
        )
        assertTrue(accepted is ProtocolDecision.Accepted)
    }

    @Test
    fun completedCommandCannotBeReplayed() {
        val protocol = SkydiveCommandProtocol()
        protocol.beginSession("s")
        assertTrue(protocol.accept(
            SkydiveCommandBatch("s", 5, listOf(SkydiveCommandEnvelope("one", "computer.text", "hello"))),
            1_000L
        ) is ProtocolDecision.Accepted)

        val replay = protocol.accept(
            SkydiveCommandBatch("s", 6, listOf(SkydiveCommandEnvelope("one", "computer.text", "hello"))),
            1_010L
        )
        assertEquals(ProtocolDecision.Rejected("Duplicate or invalid command ID"), replay)
    }
}
