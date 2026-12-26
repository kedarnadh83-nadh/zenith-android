package com.zenith.agent

/**
 * Short-lived conversational context for the current ZENITH activation.
 * It is intentionally in-memory only and bounded to avoid leaking old tasks
 * into new instructions or growing prompts without limit.
 */
class ZenithConversationMemory(
    private val maxEntries: Int = 10,
    private val maxTextLength: Int = 180
) {
    private data class Entry(val role: String, val text: String)
    private val entries = ArrayDeque<Entry>()

    @Synchronized
    fun addUserCommand(command: String) {
        add(Entry("User", command))
    }

    @Synchronized
    fun addAssistantResult(result: String) {
        if (result.isNotBlank()) add(Entry("ZENITH", result))
    }

    @Synchronized
    fun previousContext(): String {
        val snapshot = entries.toList()
        val latestUserIndex = snapshot.indexOfLast { it.role == "User" }
        return snapshot.filterIndexed { index, _ -> index != latestUserIndex }
            .joinToString("\n") { "${it.role}: ${it.text}" }
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    private fun add(entry: Entry) {
        val safeText = entry.text.trim().take(maxTextLength)
        if (safeText.isEmpty()) return
        entries.addLast(entry.copy(text = safeText))
        while (entries.size > maxEntries) entries.removeFirst()
    }
}
