package com.zenith.agent

import java.util.Locale

/**
 * Fast, deterministic interpretation for unambiguous phone-navigation commands.
 * Complex or uncertain language is deliberately left for the AI planner.
 */
object ZenithCommandInterpreter {

    fun parse(spoken: String, installedAppLabels: List<String>): AgentAction? {
        val phrase = spoken.trim().lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (phrase.isEmpty()) return null

        if (phrase in setOf("back", "go back", "previous screen", "return to previous screen")) {
            return AgentAction.Back
        }
        if (phrase in setOf("home", "go home", "go to home screen", "open home screen")) {
            return AgentAction.Home
        }
        if (phrase in setOf("scroll down", "swipe down", "move down")) {
            return AgentAction.Scroll("down")
        }
        if (phrase in setOf("scroll up", "swipe up", "move up")) {
            return AgentAction.Scroll("up")
        }

        val appQuery = Regex("^(open|launch|start|go to)\\s+(.+)$")
            .matchEntire(phrase)?.groupValues?.get(2) ?: return null
        val wanted = canonicalAppName(normalizeAppName(appQuery))
        if (wanted.isEmpty()) return null

        val exactMatch = installedAppLabels.firstOrNull { label ->
            canonicalAppName(normalizeAppName(label)) == wanted
        }
        return exactMatch?.let { AgentAction.OpenApp(it) }
    }

    private fun normalizeAppName(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")

    private fun canonicalAppName(value: String): String = when (value) {
        "googleplaystore", "playstore" -> "playstore"
        "googlechrome" -> "chrome"
        else -> value
    }
}
