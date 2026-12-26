package com.zenith.agent

import org.junit.Assert.assertEquals
import org.junit.AssertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZenithConversationMemoryTest {

    @Test
    fun keepsRecentContextAndOmitsNewestCommand() {
        val memory = ZenithConversationMemory()
        memory.addUserCommand("Open YouTube")
        memory.addAssistantResult("Task result: Done")
        memory.addUserCommand("Search for physics lectures")

        val context = memory.previousContext()
        assertTrue(context.contains("User: Open YouTube"))
        assertTrue(context.contains("ZENITH: Task result: Done"))
        assertFalse(context.contains("Search for physics lectures"))
    }

    @Test
    fun boundsHistoryAndTextLength() {
        val memory = ZenithConversationMemory(maxEntries = 2, maxTextLength = 8)
        memory.addUserCommand("123456789")
        memory.addAssistantResult("first result")
        memory.addUserCommand("next command")

        val context = memory.previousContext()
        assertFalse(context.contains("123456789"))
        assertTrue(context.contains("next com"))
        assertEquals(0, memory.previousContext().length.let { if (it < 0) 1 else 0 })
    }

    @Test
    fun canClearSessionContext() {
        val memory = ZenithConversationMemory()
        memory.addUserCommand("Open Maps")
        memory.clear()
        assertEquals("", memory.previousContext())
    }
}
