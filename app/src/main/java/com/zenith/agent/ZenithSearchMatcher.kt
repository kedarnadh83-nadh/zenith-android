package com.zenith.agent

/**
 * Conservative search-field classifier. A focused field alone is not enough:
 * typing into a chat/message composer could replace an unsent message.
 */
internal object ZenithSearchMatcher {
    fun score(metadata: String): Int {
        val tokens = metadata.lowercase()
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .toSet()

        return when {
            "search" in tokens -> 100
            "query" in tokens -> 80
            else -> 0
        }
    }
}
