package com.zenith.agent.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTranscriptBufferTest {
    @Test
    fun preservesProviderArrivalOrderAndJoinsFragments() {
        val buffer = LiveTranscriptBuffer()
        assertTrue(buffer.append("a", "Open ", 100, 200))
        assertTrue(buffer.append("b", "YouTube", 200, 500))
        assertEquals("Open YouTube", buffer.takeLatestUtteranceThrough(500))
        assertEquals(0, buffer.fragmentCount())
    }

    @Test
    fun delegationOffsetLeavesLaterFragmentsForNextTask() {
        val buffer = LiveTranscriptBuffer()
        buffer.append("a", "Open ", 100, 200)
        buffer.append("b", "Settings", 200, 400)
        buffer.append("c", "then Wi-Fi", 900, 1200)
        assertEquals("Open Settings", buffer.takeLatestUtteranceThrough(500))
        assertEquals("then Wi-Fi", buffer.takeLatestUtteranceThrough(1200))
    }

    @Test
    fun duplicateAndInvalidFragmentsAreRejected() {
        val buffer = LiveTranscriptBuffer()
        assertTrue(buffer.append("same", "Hello", 0, 100))
        assertFalse(buffer.append("same", "Hello again", 100, 200))
        assertFalse(buffer.append("bad", "time", 200, 100))
        assertFalse(buffer.append("", "missing id", 0, 1))
        assertEquals("Hello", buffer.takeLatestUtteranceThrough(100))
        assertFalse(buffer.append("same", "replayed", 101, 200))
    }

    @Test
    fun bufferRemainsBounded() {
        val buffer = LiveTranscriptBuffer(maxFragments = 2, maxChars = 20)
        buffer.append("a", "one ", 0, 1)
        buffer.append("b", "two ", 1, 2)
        buffer.append("c", "three", 2, 3)
        assertEquals(2, buffer.fragmentCount())
        assertEquals("two three", buffer.takeLatestUtteranceThrough(3))
    }

    @Test
    fun snapshotKeepsRecentAssistantContextWithoutConsumingIt() {
        val buffer = LiveTranscriptBuffer()
        buffer.append("a", "I can see YouTube. ", 1_000, 1_800)
        buffer.append("b", "Would you like me to open it?", 1_800, 3_000)
        buffer.append("c", "A later statement", 5_000, 5_500)
        assertEquals(
            "I can see YouTube. Would you like me to open it?",
            buffer.snapshotThrough(3_500)
        )
        assertEquals(3, buffer.fragmentCount())
    }

    @Test
    fun snapshotExcludesFutureAndStaleTranscript() {
        val buffer = LiveTranscriptBuffer()
        buffer.append("old", "Old assistant text", 100, 500)
        buffer.append("new", "Future text", 9_000, 9_500)
        assertEquals("", buffer.snapshotThrough(8_000, maxAgeMs = 2_000))
        assertEquals(2, buffer.fragmentCount())
    }

    @Test
    fun latestUtteranceSnapshotIsNonConsumingAndSplitsLongPauses() {
        val buffer = LiveTranscriptBuffer()
        buffer.append("old-a", "Earlier question ", 100, 400)
        buffer.append("old-b", "about weather", 400, 900)
        buffer.append("new-a", "Stop ", 5_000, 5_200)
        buffer.append("new-b", "this task", 5_200, 5_700)

        assertEquals("Stop this task", buffer.snapshotLatestUtteranceThrough(6_000))
        assertEquals(4, buffer.fragmentCount())
        assertEquals("Stop this task", buffer.snapshotLatestUtteranceThrough(6_000))
    }

    @Test
    fun latestUtteranceSnapshotRejectsStaleAndFutureFragments() {
        val buffer = LiveTranscriptBuffer()
        buffer.append("old", "Stop", 100, 500)
        buffer.append("future", "cancel", 9_000, 9_500)

        assertEquals("", buffer.snapshotLatestUtteranceThrough(8_000, maxAgeMs = 2_000))
        assertEquals("", buffer.snapshotLatestUtteranceThrough(-1))
        assertEquals(2, buffer.fragmentCount())
    }

    @Test
    fun clearRemovesAllFragmentsAndDeduplicationState() {
        val buffer = LiveTranscriptBuffer()
        buffer.append("a", "First", 0, 1)
        buffer.clear()
        assertEquals(0, buffer.fragmentCount())
        assertTrue(buffer.append("a", "Second", 2, 3))
        assertEquals("Second", buffer.takeLatestUtteranceThrough(3))
    }
    @Test
    fun onlyLatestUtteranceIsUsedAfterAConversationPause() {
        val buffer = LiveTranscriptBuffer()
        buffer.append("old-1", "What is ", 100, 300)
        buffer.append("old-2", "on this screen?", 300, 900)
        buffer.append("new-1", "Open ", 5_000, 5_200)
        buffer.append("new-2", "YouTube", 5_200, 5_800)
        assertEquals("Open YouTube", buffer.takeLatestUtteranceThrough(6_000))
    }

    @Test
    fun staleTranscriptCannotTriggerANewDelegation() {
        val buffer = LiveTranscriptBuffer()
        buffer.append("old", "Open Settings", 100, 900)
        assertEquals("", buffer.takeLatestUtteranceThrough(12_000))
    }

    @Test
    fun longPauseSplitsUtterancesInsteadOfCombiningCommands() {
        val buffer = LiveTranscriptBuffer()
        buffer.append("first", "Open ", 100, 300)
        buffer.append("second", "YouTube", 4_000, 4_500)
        assertEquals("YouTube", buffer.takeLatestUtteranceThrough(4_600))
    }

}
