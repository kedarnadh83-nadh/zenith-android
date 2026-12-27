package com.zenith.agent.live

import java.util.Locale

/**
 * Exact-phrase allowlist for voice interruption. This deliberately avoids
 * treating ordinary task requests such as "stop the music" as cancellation.
 */
object LiveInterruptionCommand {
    private val cancelPhrases = setOf(
        "stop",
        "stop task",
        "stop this task",
        "stop it",
        "stop that",
        "cancel",
        "cancel task",
        "cancel this task",
        "cancel it",
        "cancel that",
        "abort task",
        "pause task",
        "dont continue",
        "do not continue"
    )

    fun isCancelInstruction(spoken: String): Boolean {
        if (spoken.isBlank() || spoken.length > 1200) return false
        val normalized = spoken.lowercase(Locale.ROOT)
            .replace("don't", "dont")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
        return normalized in cancelPhrases
    }
}
