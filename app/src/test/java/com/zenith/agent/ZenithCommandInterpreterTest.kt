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
    @Test
    fun preservesOriginalDictatedTextWithoutAiPlanning() {
        assertEquals(
            AgentAction.TypeFocused("Hello, Kedarnadh! How are you?"),
            ZenithCommandInterpreter.parse("Type Hello, Kedarnadh! How are you?", emptyList())
        )
        assertEquals(
            AgentAction.TypeFocused("Meeting at 5:30 PM."),
            ZenithCommandInterpreter.parse("write Meeting at 5:30 PM.", emptyList())
        )
    }

    @Test
    fun recognizesSearchQueriesLocallyAndPreservesText() {
        assertEquals(
            AgentAction.Search("Physics lectures for intermediate"),
            ZenithCommandInterpreter.parse("Search for Physics lectures for intermediate", emptyList())
        )
        assertEquals(
            AgentAction.Search("weather tomorrow"),
            ZenithCommandInterpreter.parse("find weather tomorrow", emptyList())
        )
    }

    @Test
    fun minimizesCurrentAppForCloseCommands() {
        assertEquals(AgentAction.Home, ZenithCommandInterpreter.parse("close this app", emptyList()))
        assertEquals(AgentAction.Home, ZenithCommandInterpreter.parse("close YouTube", listOf("YouTube")))
    }

    @Test
    fun acceptsNaturalAppLaunchPhrasing() {
        assertEquals(
            AgentAction.OpenApp("YouTube"),
            ZenithCommandInterpreter.parse("Please open YouTube please", listOf("YouTube", "Chrome"))
        )
        assertEquals(
            AgentAction.OpenApp("Gmail"),
            ZenithCommandInterpreter.parse("open app Gmail", listOf("Gmail", "Calendar"))
        )
    }

}
