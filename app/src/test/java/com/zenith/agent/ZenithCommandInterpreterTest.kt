package com.zenith.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZenithCommandInterpreterTest {

    @Test
    fun recognizesBackAndHomeCommands() {
        assertEquals(AgentAction.Back, ZenithCommandInterpreter.parse("Go back", emptyList()))
        assertEquals(AgentAction.Home, ZenithCommandInterpreter.parse("go to home screen", emptyList()))
    }

    @Test
    fun recognizesScrollDirections() {
        assertEquals(AgentAction.Scroll("down"), ZenithCommandInterpreter.parse("Scroll down", emptyList()))
        assertEquals(AgentAction.Scroll("up"), ZenithCommandInterpreter.parse("swipe up", emptyList()))
    }

    @Test
    fun resolvesCommonPlayStoreNameToInstalledLabel() {
        assertEquals(
            AgentAction.OpenApp("Play Store"),
            ZenithCommandInterpreter.parse("Open Google Play Store", listOf("Play Store", "YouTube"))
        )
    }

    @Test
    fun doesNotGuessUnknownAppsOrComplexRequests() {
        assertNull(ZenithCommandInterpreter.parse("Open an app for editing photos", listOf("Photos", "Gallery")))
        assertNull(ZenithCommandInterpreter.parse("Find a good photo editor", listOf("Play Store")))
    }
}
