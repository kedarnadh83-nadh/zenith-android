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
        assertEquals("Open YouTube", buffer.takeThrough(500))
        assertEquals(0, buffer.fragmentCount())
    }

    @Test
    fun delegationOffsetLeavesLaterFragmentsForNextTask() {
        val buffer = LiveTranscriptBuffer()
        buffer.append("a", "Open ", 100, 200)
        buffer.append("b", "Settings", 200, 400)
        buffer.append("c", "then Wi-Fi", 900, 1200)
        assertEquals("Open Settings", buffer.takeThrough(500))
        assertEquals("then Wi-Fi", buffer.takeThrough(1200))
    }

    @Test
    fun duplicateAndInvalidFragmentsAreRejected() {
        val buffer = LiveTranscriptBuffer()
        assertTrue(buffer.append("same", "Hello", 0, 100))
        assertFalse(buffer.append("same", "Hello again", 100, 200))
        assertFalse(buffer.append("bad", "time", 200, 100))
        assertFalse(buffer.append("", "missing id", 0, 1))
        assertEquals("Hello", buffer.takeThrough(100))
        assertFalse(buffer.append("same", "replayed", 101, 200))
    }

    @Test
    fun bufferRemainsBounded() {
        val buffer = LiveTranscriptBuffer(maxFragments = 2, maxChars = 20)
        buffer.append("a", "one ", 0, 1)
        buffer.append("b", "two ", 1, 2)
        buffer.append("c", "three", 2, 3)
        assertEquals(2, buffer.fragmentCount())
        assertEquals("two three", buffer.takeThrough(3))
    }

    @Test
    fun clearRemovesAllFragmentsAndDeduplicationState() {
        val buffer = LiveTranscriptBuffer()
        buffer.append("a", "First", 0, 1)
        buffer.clear()
        assertEquals(0, buffer.fragmentCount())
        assertTrue(buffer.append("a", "Second", 2, 3))
        assertEquals("Second", buffer.takeThrough(3))
    }
}
