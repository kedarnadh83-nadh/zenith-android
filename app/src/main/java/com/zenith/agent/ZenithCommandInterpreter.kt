package com.zenith.agent

import java.util.Locale

/**
 * Fast local command routing. It preserves dictated text exactly and leaves
 * uncertain or multi-step requests to the AI planner.
 */
object ZenithCommandInterpreter {

    fun parse(spoken: String, installedAppLabels: List<String>): AgentAction? {
        val raw = spoken.trim()
        if (raw.isEmpty()) return null
        // Strip an explicit wake-name prefix without altering dictated text payloads.
        val command = raw.replace(
            Regex("^(?:(?:hey|okay|ok)\\s+)?zenith[,:]?\\s+", RegexOption.IGNORE_CASE),
            ""
        ).trim().ifBlank { raw }

        // A named recipient is resolved only through Android's visible contact picker.
        val namedMessageMatch = Regex(
            "^(?:(?:please )?send )?(?:a )?(?:message|text|sms)\\s+(?:to\\s+)?([A-Za-z][A-Za-z .'-]{0,59}?)\\s+(?:saying|that says|with message)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).matchEntire(command)
        if (namedMessageMatch != null) {
            val contactName = namedMessageMatch.groupValues[1].trim()
            val message = namedMessageMatch.groupValues[2].trim()
            if (contactName.isNotBlank() && message.isNotBlank() && message.length <= 500) {
                return AgentAction.ComposeSmsToContact(contactName, message)
            }
        }

        // Message commands only prepare an SMS draft; they never send it.
        val messageMatch = Regex(
            "^(?:(?:please )?send )?(?:a )?(?:message|text|sms)\\s+(?:to\\s+)?(\\+?[0-9][0-9\\s().-]{5,}[0-9])\\s+(?:saying|that says|with message)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).matchEntire(command)
        if (messageMatch != null) {
            val rawNumber = messageMatch.groupValues[1]
            val digits = rawNumber.filter { it.isDigit() }
            val phone = (if (rawNumber.trimStart().startsWith("+")) "+" else "") + digits
            val message = messageMatch.groupValues[2].trim()
            if (digits.length in 7..15 && message.isNotBlank() && message.length <= 500) {
                return AgentAction.ComposeSms(phone, message)
            }
        }

        // Direct website navigation is accepted only for a valid HTTP(S) host.
        parseWebsiteUrl(command)?.let { return AgentAction.OpenUrl(it) }

        // Open only an explicit, supported Android settings page; never toggle a setting silently.
        val settingsPhrase = normalizeCommand(command)
        val requestedSettings = when {
            settingsPhrase in setOf("settings", "open settings", "show settings", "go to settings",
                "open system settings", "show system settings") -> "general"
            else -> Regex("^(?:please )?(?:open|show|go to) (?:the )?(.+?) settings$")
                .matchEntire(settingsPhrase)?.groupValues?.get(1)
        }
        val settingsSection = when (requestedSettings?.replace(" ", "")) {
            "wifi", "wi fi", "wireless", "network", "networkwifi" -> "wifi"
            "bluetooth" -> "bluetooth"
            "display", "screen", "brightness" -> "display"
            "sound", "audio", "volume" -> "sound"
            "location" -> "location"
            "apps", "applications" -> "apps"
            "security" -> "security"
            "general" -> "general"
            else -> null
        }
        if (settingsSection != null) return AgentAction.OpenSettings(settingsSection)

        // Native screenshot capture is explicitly user-triggered through Android's system UI.
        if (settingsPhrase in setOf(
                "screenshot", "take screenshot", "take a screenshot", "capture screenshot",
                "capture a screenshot", "take screen shot", "capture screen"
            )
        ) return AgentAction.TakeScreenshot

        // Simple device facts are answered locally without sending them to an AI service.
        when (settingsPhrase) {
            "what time is it", "tell me the time", "current time", "what is the time",
            "whats the time", "time now" ->
                return AgentAction.SpeakDeviceInfo("time")
            "what date is it", "todays date", "what is todays date",
            "what day is it", "current date", "tell me the date", "date today" ->
                return AgentAction.SpeakDeviceInfo("date")
            "battery level", "battery percentage", "battery status", "how much battery",
            "what is my battery level", "whats my battery level", "battery remaining" ->
                return AgentAction.SpeakDeviceInfo("battery")
        }

        // Screen reading is explicitly user-triggered and speaks only visible, non-password text.
        if (settingsPhrase in setOf(
                "read screen", "read this screen", "read whats on screen",
                "read what s on screen", "read what is on screen", "read page", "read this page",
                "speak screen", "read aloud"
            )
        ) return AgentAction.ReadScreen

        // Adjust media volume locally without opening settings or changing other audio streams.
        when (settingsPhrase) {
            "volume up", "increase volume", "turn volume up", "turn up volume", "raise volume" ->
                return AgentAction.AdjustVolume("up")
            "volume down", "decrease volume", "turn volume down", "turn down volume", "lower volume" ->
                return AgentAction.AdjustVolume("down")
            "mute volume", "mute media", "mute music" ->
                return AgentAction.AdjustVolume("mute")
            "unmute volume", "unmute media", "unmute music" ->
                return AgentAction.AdjustVolume("unmute")
        }

        // Control the currently active media session using Android media-key events.
        when (settingsPhrase) {
            "pause music", "pause media", "pause playback", "pause song" ->
                return AgentAction.MediaControl("pause")
            "play music", "resume music", "resume playback", "continue music", "play media" ->
                return AgentAction.MediaControl("play")
            "next track", "next song", "skip track", "skip song" ->
                return AgentAction.MediaControl("next")
            "previous track", "previous song", "go to previous track" ->
                return AgentAction.MediaControl("previous")
            "toggle music", "toggle playback", "play pause", "play or pause" ->
                return AgentAction.MediaControl("toggle")
        }

        // Dismiss an open Android system panel with Back; do not force-stop its underlying app.
        when (settingsPhrase) {
            "close notifications", "close notification panel", "close notification shade",
            "dismiss notifications", "hide notifications", "close quick settings",
            "close quick settings panel", "dismiss quick settings", "close recent apps",
            "close recent apps panel", "close app switcher", "dismiss app switcher" ->
                return AgentAction.Back
        }

        // These actions open Android system panels; they never toggle individual controls.
        when (settingsPhrase) {
            "open notifications", "show notifications", "open notification panel",
            "show notification panel", "pull down notifications" ->
                return AgentAction.OpenSystemPanel("notifications")
            "open quick settings", "show quick settings", "open quick settings panel",
            "show quick settings panel" ->
                return AgentAction.OpenSystemPanel("quick_settings")
            "open recent apps", "show recent apps", "open recent apps screen",
            "show recent apps screen", "open app switcher", "show app switcher",
            "open recent apps panel" ->
                return AgentAction.OpenSystemPanel("recents")
        }

        // Preserve the user's original casing and punctuation for dictated text.
        extractPayload(raw, listOf("type", "write", "enter", "text"))?.let {
            return AgentAction.TypeFocused(it)
        }
        // Common two-part request: opening an app and searching it can be routed locally.
        // SearchInApp performs launch, foreground verification, search, and result verification.
        val openThenSearch = Regex(
            "^(?:please )?(?:open|launch|start)\\s+(.+?)\\s+(?:and|then|,\\s*then)\\s+(?:search|find)\\s+(?:for\\s+)?(.+)$",
            RegexOption.IGNORE_CASE
        ).matchEntire(command)
        if (openThenSearch != null) {
            val requestedApp = cleanAppRequest(openThenSearch.groupValues[1])
            val query = openThenSearch.groupValues[2].trim()
            val wantedApp = canonicalAppName(normalizeAppName(requestedApp))
            val installedMatch = installedAppLabels.firstOrNull { label ->
                canonicalAppName(normalizeAppName(label)) == wantedApp
            }
            if (installedMatch != null && query.isNotBlank() && query.length <= 300) {
                return AgentAction.SearchInApp(installedMatch, query)
            }
        }

        // Route an explicit "search [installed app] for [query]" request as one local task.
        // Unknown app names stay with the AI planner instead of becoming a misleading web search.
        val appSearchMatch = Regex(
            "^(?:please )?(?:search|find)\\s+(?:in|on)\\s+(?!for\\s)(.+?)\\s+for\\s+(.+)$|^(?:please )?(?:search|find)\\s+(?!for\\s)(.+?)\\s+for\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).matchEntire(command)
        if (appSearchMatch != null) {
            val requestedApp = (appSearchMatch.groupValues[1].ifBlank {
                appSearchMatch.groupValues[3]
            }).trim().removePrefix("the ")
            val query = appSearchMatch.groupValues[2].ifBlank {
                appSearchMatch.groupValues[4]
            }.trim()
            if (query.isNotBlank() && query.length <= 300) {
                val wantedApp = canonicalAppName(normalizeAppName(cleanAppRequest(requestedApp)))
                val installedMatch = installedAppLabels.firstOrNull { label ->
                    canonicalAppName(normalizeAppName(label)) == wantedApp
                }
                if (installedMatch != null) {
                    return AgentAction.SearchInApp(installedMatch, query)
                }
                return null
            }
        }

        extractPayload(command, listOf("search for", "search", "find"))?.let { query ->
            // "Find a good ..." is usually an open-ended task, not a literal search.
            // Keep it for the planner instead of silently searching those words.
            val isOpenEndedFind = normalizeCommand(command).startsWith("find ") &&
                normalizeCommand(query).matches(Regex("^(a|an|the)\\s+.*"))
            if (!isOpenEndedFind) return AgentAction.Search(query)
        }

        val phrase = normalizeCommand(command)
        if (phrase in setOf(
                "back", "go back", "previous screen", "return to previous screen",
                "close keyboard", "hide keyboard"
            )
        ) return AgentAction.Back

        val closeTarget = phrase.removePrefix("close ").removePrefix("app ")
        if (phrase.startsWith("close ") && installedAppLabels.any {
                normalizeAppName(cleanAppRequest(it)) == normalizeAppName(cleanAppRequest(closeTarget))
            }
        ) return AgentAction.Home

        if (phrase in setOf(
                "home", "go home", "go to home screen", "open home screen",
                "close", "close app", "close this app", "close current app",
                "minimize app", "minimise app"
            )
        ) return AgentAction.Home

        if (phrase in setOf("scroll down", "swipe down", "move down")) {
            return AgentAction.Scroll("down")
        }
        if (phrase in setOf("scroll up", "swipe up", "move up")) {
            return AgentAction.Scroll("up")
        }

        val appQuery = Regex(
            "^(?:please )?(?:open|launch|start|go to)\\s+(?:app )?(.+?)(?: please)?$"
        ).matchEntire(phrase)?.groupValues?.get(1) ?: return null

        val wanted = canonicalAppName(normalizeAppName(cleanAppRequest(appQuery)))
        if (wanted.isEmpty()) return null

        val exactMatch = installedAppLabels.firstOrNull { label ->
            canonicalAppName(normalizeAppName(label)) == wanted
        }
        return exactMatch?.let { AgentAction.OpenApp(it) }
    }

    private fun extractPayload(raw: String, prefixes: List<String>): String? {
        for (prefix in prefixes.sortedByDescending { it.length }) {
            val match = Regex(
                "^" + Regex.escape(prefix) + "\\s+(.+)$",
                RegexOption.IGNORE_CASE
            ).matchEntire(raw) ?: continue
            return match.groupValues[1].trim().takeIf { it.isNotBlank() && it.length <= 500 }
        }
        return null
    }

    private fun normalizeCommand(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace(Regex("['’]"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun normalizeAppName(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")

    private fun cleanAppRequest(value: String): String =
        value.trim()
            .replace(Regex("^the\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+(?:application|app)$", RegexOption.IGNORE_CASE), "")
            .trim()


    private fun parseWebsiteUrl(command: String): String? {
        val match = Regex(
            "^(?:please )?(?:open|go to|visit)\\s+(?:(?:the )?(?:website|site|url)\\s+)?(https?://\\S+|[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+(?:/\\S*)?)$",
            RegexOption.IGNORE_CASE
        ).matchEntire(command.trim()) ?: return null
        val candidate = match.groupValues[1].trim().trimEnd('.', ',', ';', '!', '?', ')', ']')
        if (candidate.isBlank() || candidate.length > 2048 || candidate.any { it.isWhitespace() }) return null
        val withScheme = if (candidate.startsWith("http://", true) || candidate.startsWith("https://", true)) {
            candidate
        } else {
            "https://$candidate"
        }
        return runCatching {
            val uri = java.net.URI(withScheme).normalize()
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            if (scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.rawUserInfo == null) {
                uri.toASCIIString()
            } else null
        }.getOrNull()
    }

    private fun canonicalAppName(value: String): String = when (value) {
        "googleplaystore", "playstore" -> "playstore"
        "googlechrome" -> "chrome"
        else -> value
    }
}
