package com.zenith.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZenithCommandInterpreterTest {

    @Test
    fun searchNeverTargetsAnOrdinaryFocusedTextField() {
        assertEquals(0, ZenithSearchMatcher.score("EditText focused compose message"))
        assertEquals(0, ZenithSearchMatcher.score("comment input field"))
        assertEquals(100, ZenithSearchMatcher.score("Search messages EditText"))
        assertEquals(100, ZenithSearchMatcher.score("com.example:id/search_src_text"))
        assertEquals(80, ZenithSearchMatcher.score("query input"))
    }

    @Test
    fun verifiesDictatedTextOnlyInTheFocusedEditableNonPasswordField() {
        val text = "Hello there"
        assertEquals(
            true,
            ZenithTypingVerifier.wasTypedIntoFields(
                listOf(ZenithTypingVerifier.Field("Hello there", true, true, false)),
                text
            )
        )
        assertEquals(
            false,
            ZenithTypingVerifier.wasTypedIntoFields(
                listOf(ZenithTypingVerifier.Field("Hello there", true, false, false)),
                text
            )
        )
        assertEquals(
            false,
            ZenithTypingVerifier.wasTypedIntoFields(
                listOf(ZenithTypingVerifier.Field("Hello there", false, true, false)),
                text
            )
        )
        assertEquals(
            false,
            ZenithTypingVerifier.wasTypedIntoFields(
                listOf(ZenithTypingVerifier.Field("Hello there", true, true, true)),
                text
            )
        )
        assertEquals(
            false,
            ZenithTypingVerifier.wasTypedIntoFields(
                listOf(
                    ZenithTypingVerifier.Field("Hello there", false, false, false),
                    ZenithTypingVerifier.Field("Unrelated field", true, true, false)
                ),
                text
            )
        )
    }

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
    fun routesOpenThenSearchAsOneLocalAppTask() {
        assertEquals(
            AgentAction.SearchInApp("YouTube", "Physics lectures for intermediate"),
            ZenithCommandInterpreter.parse(
                "Open YouTube and search for Physics lectures for intermediate",
                listOf("YouTube", "Chrome")
            )
        )
        assertEquals(
            AgentAction.SearchInApp("Chrome", "Telangana board exam timetable"),
            ZenithCommandInterpreter.parse(
                "Please launch the Chrome app and find Telangana board exam timetable",
                listOf("Chrome", "YouTube")
            )
        )
        assertNull(
            ZenithCommandInterpreter.parse(
                "Open UnknownApp and search for physics",
                listOf("YouTube", "Chrome")
            )
        )
        assertEquals(
            AgentAction.SearchInApp("YouTube", "Physics lectures"),
            ZenithCommandInterpreter.parse(
                "Open YouTube, then search for Physics lectures",
                listOf("YouTube", "Chrome")
            )
        )
        assertEquals(
            AgentAction.SearchInApp("Chrome", "Telangana exam timetable"),
            ZenithCommandInterpreter.parse(
                "Launch Chrome then find Telangana exam timetable",
                listOf("Chrome", "YouTube")
            )
        )
    }

    @Test
    fun routesSearchToTheNamedInstalledAppAndPreservesTheQuery() {
        assertEquals(
            AgentAction.SearchInApp("YouTube", "Physics lectures for intermediate"),
            ZenithCommandInterpreter.parse(
                "Search YouTube for Physics lectures for intermediate",
                listOf("YouTube", "Chrome")
            )
        )
        assertEquals(
            AgentAction.SearchInApp("Chrome", "Telangana intermediate physics"),
            ZenithCommandInterpreter.parse(
                "Please search in Chrome for Telangana intermediate physics",
                listOf("Chrome", "YouTube")
            )
        )
        assertNull(
            ZenithCommandInterpreter.parse(
                "Search UnknownApp for physics lectures",
                listOf("YouTube", "Chrome")
            )
        )
        assertEquals(
            AgentAction.SearchInApp("YouTube", "Physics lectures"),
            ZenithCommandInterpreter.parse(
                "Search in the YouTube app for Physics lectures",
                listOf("YouTube", "Chrome")
            )
        )
    }

    @Test
    fun minimizesCurrentAppForCloseCommands() {
        assertEquals(AgentAction.Home, ZenithCommandInterpreter.parse("close this app", emptyList()))
        assertEquals(AgentAction.Home, ZenithCommandInterpreter.parse("close YouTube", listOf("YouTube")))
        assertEquals(
            AgentAction.Home,
            ZenithCommandInterpreter.parse("close the YouTube app", listOf("YouTube"))
        )
    }

    @Test
    fun acceptsExplicitZenithWakeNameBeforeCommands() {
        assertEquals(
            AgentAction.OpenApp("YouTube"),
            ZenithCommandInterpreter.parse(
                "Hey Zenith, open YouTube",
                listOf("YouTube", "Chrome")
            )
        )
        assertEquals(
            AgentAction.SearchInApp("YouTube", "Physics lectures"),
            ZenithCommandInterpreter.parse(
                "Zenith, search YouTube for Physics lectures",
                listOf("YouTube", "Chrome")
            )
        )
        assertEquals(
            AgentAction.ComposeSmsToContact("Rahul", "I will call you later"),
            ZenithCommandInterpreter.parse(
                "Okay Zenith, message Rahul saying I will call you later",
                emptyList()
            )
        )
    }

    @Test
    fun doesNotRemoveZenithFromDictatedText() {
        assertEquals(
            AgentAction.TypeFocused("Zenith is my assistant"),
            ZenithCommandInterpreter.parse(
                "type Zenith is my assistant",
                emptyList()
            )
        )
    }

    @Test
    fun routesExplicitSystemSettingsCommandsToSupportedPages() {
        assertEquals(
            AgentAction.OpenSettings("wifi"),
            ZenithCommandInterpreter.parse("Hey Zenith, open Wi-Fi settings", emptyList())
        )
        assertEquals(
            AgentAction.OpenSettings("bluetooth"),
            ZenithCommandInterpreter.parse("show Bluetooth settings", emptyList())
        )
        assertEquals(
            AgentAction.OpenSettings("display"),
            ZenithCommandInterpreter.parse("open display settings", emptyList())
        )
        assertEquals(
            AgentAction.OpenSettings("location"),
            ZenithCommandInterpreter.parse("go to location settings", emptyList())
        )
        assertEquals(
            AgentAction.OpenSettings("general"),
            ZenithCommandInterpreter.parse("open settings", emptyList())
        )
        assertNull(
            ZenithCommandInterpreter.parse("open unsupported settings", emptyList())
        )
    }

    @Test
    fun opensAndroidNotificationAndQuickSettingsPanels() {
        assertEquals(
            AgentAction.OpenSystemPanel("notifications"),
            ZenithCommandInterpreter.parse("Hey Zenith, open notifications", emptyList())
        )
        assertEquals(
            AgentAction.OpenSystemPanel("notifications"),
            ZenithCommandInterpreter.parse("show notification panel", emptyList())
        )
        assertEquals(
            AgentAction.OpenSystemPanel("quick_settings"),
            ZenithCommandInterpreter.parse("open quick settings", emptyList())
        )
        assertEquals(
            AgentAction.OpenSystemPanel("quick_settings"),
            ZenithCommandInterpreter.parse("Hey Zenith, show quick settings panel", emptyList())
        )
        assertEquals(
            AgentAction.OpenSystemPanel("recents"),
            ZenithCommandInterpreter.parse("Hey Zenith, show recent apps", emptyList())
        )
        assertEquals(
            AgentAction.OpenSystemPanel("recents"),
            ZenithCommandInterpreter.parse("open app switcher", emptyList())
        )
        assertEquals(
            AgentAction.OpenSystemPanel("recents"),
            ZenithCommandInterpreter.parse("open recent apps panel", emptyList())
        )
        assertEquals(
            AgentAction.Back,
            ZenithCommandInterpreter.parse("close notifications", emptyList())
        )
        assertEquals(
            AgentAction.Back,
            ZenithCommandInterpreter.parse("dismiss quick settings", emptyList())
        )
        assertEquals(
            AgentAction.Back,
            ZenithCommandInterpreter.parse("close app switcher", emptyList())
        )
    }

    @Test
    fun parsesReadScreenCommands() {
        assertEquals(AgentAction.ReadScreen, ZenithCommandInterpreter.parse("read screen", emptyList()))
        assertEquals(AgentAction.ReadScreen, ZenithCommandInterpreter.parse("Hey Zenith, read this screen", emptyList()))
        assertEquals(AgentAction.ReadScreen, ZenithCommandInterpreter.parse("read what's on screen", emptyList()))
        assertEquals(AgentAction.ReadScreen, ZenithCommandInterpreter.parse("read this page", emptyList()))
    }

    @Test
    fun parsesDirectWebsiteCommandsSafely() {
        assertEquals(
            AgentAction.OpenUrl("https://example.com"),
            ZenithCommandInterpreter.parse("open website example.com", emptyList())
        )
        assertEquals(
            AgentAction.OpenUrl("https://www.youtube.com/watch?v=abc"),
            ZenithCommandInterpreter.parse("Hey Zenith, go to https://www.youtube.com/watch?v=abc", emptyList())
        )
        assertEquals(
            AgentAction.OpenUrl("https://example.org/path"),
            ZenithCommandInterpreter.parse("visit example.org/path", emptyList())
        )
        assertEquals(null, ZenithCommandInterpreter.parse("open javascript:alert(1)", emptyList()))
        assertEquals(null, ZenithCommandInterpreter.parse("open file:///etc/passwd", emptyList()))
        assertEquals(null, ZenithCommandInterpreter.parse("open example", emptyList()))
    }

    @Test
    fun parsesMediaVolumeCommands() {
        assertEquals(AgentAction.AdjustVolume("up"), ZenithCommandInterpreter.parse("volume up", emptyList()))
        assertEquals(AgentAction.AdjustVolume("up"), ZenithCommandInterpreter.parse("Hey Zenith, increase volume", emptyList()))
        assertEquals(AgentAction.AdjustVolume("down"), ZenithCommandInterpreter.parse("turn volume down", emptyList()))
        assertEquals(AgentAction.AdjustVolume("mute"), ZenithCommandInterpreter.parse("mute media", emptyList()))
        assertEquals(AgentAction.AdjustVolume("unmute"), ZenithCommandInterpreter.parse("unmute volume", emptyList()))
    }

    @Test
    fun parsesMediaPlaybackCommands() {
        assertEquals(AgentAction.MediaControl("pause"), ZenithCommandInterpreter.parse("pause music", emptyList()))
        assertEquals(AgentAction.MediaControl("play"), ZenithCommandInterpreter.parse("Hey Zenith, resume playback", emptyList()))
        assertEquals(AgentAction.MediaControl("next"), ZenithCommandInterpreter.parse("next song", emptyList()))
        assertEquals(AgentAction.MediaControl("previous"), ZenithCommandInterpreter.parse("previous track", emptyList()))
        assertEquals(AgentAction.MediaControl("toggle"), ZenithCommandInterpreter.parse("play or pause", emptyList()))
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
        assertEquals(
            AgentAction.OpenApp("YouTube"),
            ZenithCommandInterpreter.parse("Open the YouTube app", listOf("YouTube", "Chrome"))
        )
    }

    @Test
    fun messageCommandOpensOnlyAValidatedSmsDraftAction() {
        assertEquals(
            AgentAction.ComposeSms("+919876543210", "Hello, how are you?"),
            ZenithCommandInterpreter.parse(
                "Send message to +91 98765 43210 saying Hello, how are you?",
                emptyList()
            )
        )
        assertEquals(
            AgentAction.ComposeSms("9876543210", "I will call you later."),
            ZenithCommandInterpreter.parse(
                "message 9876543210 saying I will call you later.",
                emptyList()
            )
        )
    }

    @Test
    fun rejectsSmsCommandsWithInvalidNumbersOrMissingMessage() {
        assertNull(ZenithCommandInterpreter.parse("message 123 saying hello", emptyList()))
        assertNull(ZenithCommandInterpreter.parse("message 9876543210", emptyList()))
        assertNull(ZenithCommandInterpreter.parse("message 123456789012345678 saying hello", emptyList()))
    }

    @Test
    fun namedRecipientCommandOpensAndroidContactPickerAction() {
        assertEquals(
            AgentAction.ComposeSmsToContact("Rahul", "I will call you later."),
            ZenithCommandInterpreter.parse(
                "Message Rahul saying I will call you later.",
                emptyList()
            )
        )
        assertEquals(
            AgentAction.ComposeSmsToContact("Anita Sharma", "Are you available?"),
            ZenithCommandInterpreter.parse(
                "Send a text to Anita Sharma saying Are you available?",
                emptyList()
            )
        )
    }

    @Test
    fun recognizesExplicitScreenshotCommands() {
        assertEquals(
            AgentAction.TakeScreenshot,
            ZenithCommandInterpreter.parse("take a screenshot", emptyList())
        )
        assertEquals(
            AgentAction.TakeScreenshot,
            ZenithCommandInterpreter.parse("Hey Zenith, capture screenshot", emptyList())
        )
        assertEquals(
            AgentAction.TakeScreenshot,
            ZenithCommandInterpreter.parse("capture screen", emptyList())
        )
        assertNull(ZenithCommandInterpreter.parse("take a photo", emptyList()))
    }

    @Test
    fun recognizesLocalTimeDateAndBatteryQueries() {
        assertEquals(
            AgentAction.SpeakDeviceInfo("time"),
            ZenithCommandInterpreter.parse("Hey Zenith, what time is it?", emptyList())
        )
        assertEquals(
            AgentAction.SpeakDeviceInfo("time"),
            ZenithCommandInterpreter.parse("what's the time", emptyList())
        )
        assertEquals(
            AgentAction.SpeakDeviceInfo("date"),
            ZenithCommandInterpreter.parse("what is today's date", emptyList())
        )
        assertEquals(
            AgentAction.SpeakDeviceInfo("battery"),
            ZenithCommandInterpreter.parse("battery percentage", emptyList())
        )
        assertEquals(
            AgentAction.SpeakDeviceInfo("battery"),
            ZenithCommandInterpreter.parse("what's my battery level", emptyList())
        )
        assertNull(ZenithCommandInterpreter.parse("tell me a joke", emptyList()))
    }

}
