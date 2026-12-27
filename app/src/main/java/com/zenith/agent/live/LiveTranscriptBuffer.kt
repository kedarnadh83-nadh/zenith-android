package com.zenith.agent.live

/**
 * Collects GPT-Live transcript fragments until a client-delegation offset.
 * Fragments are kept in arrival order (the provider's documented ordering),
 * deduplicated by event ID, and bounded to avoid untrusted transcript growth.
 */
class LiveTranscriptBuffer(
    private val maxFragments: Int = 160,
    private val maxChars: Int = 6_000
) {
    private data class Fragment(
        val eventId: String,
        val delta: String,
        val startMs: Long,
        val endMs: Long
    )

    private val fragments = ArrayList<Fragment>()
    private val seenIds = LinkedHashSet<String>()
    private var charCount = 0

    @Synchronized
    fun append(eventId: String, delta: String, startMs: Long, endMs: Long): Boolean {
        if (eventId.isBlank() || eventId.length > 256 || delta.isBlank() ||
            delta.length > maxChars || startMs < 0L || endMs < startMs ||
            !seenIds.add(eventId)
        ) return false

        fragments.add(Fragment(eventId, delta, startMs, endMs))
        charCount += delta.length
        while (fragments.size > maxFragments || charCount > maxChars) {
            val removed = fragments.removeAt(0)
            charCount -= removed.delta.length
        }
        while (seenIds.size > maxFragments * 4) {
            val oldestId = seenIds.firstOrNull() ?: break
            seenIds.remove(oldestId)
        }
        return true
    }

    /**
     * Returns and removes fragments that began at or before the delegation
     * offset. A fragment overlapping the offset is retained whole because
     * provider fragments are the smallest transcript unit exposed by GPT-Live.
     */
    @Synchronized
    fun takeThrough(offsetMs: Long): String {
        if (offsetMs < 0L) return ""
        val selected = fragments.filter { it.startMs <= offsetMs }
        if (selected.isEmpty()) return ""
        val selectedIds = selected.mapTo(HashSet()) { it.eventId }
        val result = selected.joinToString(separator = "") { it.delta }.trim()
        val remaining = fragments.filterNot { it.eventId in selectedIds }
        fragments.clear()
        fragments.addAll(remaining)
        charCount = fragments.sumOf { it.delta.length }
        return result
    }

    @Synchronized
    fun clear() {
        fragments.clear()
        seenIds.clear()
        charCount = 0
    }

    @Synchronized
    fun fragmentCount(): Int = fragments.size
}
