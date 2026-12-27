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
     * Returns the latest contiguous user utterance ending near the delegation
     * offset. Earlier non-delegated questions are discarded, so they cannot
     * accidentally be concatenated into a later phone command.
     */
    @Synchronized
    fun takeLatestUtteranceThrough(
        offsetMs: Long,
        maxGapMs: Long = 2_500L,
        maxAgeMs: Long = 8_000L
    ): String {
        if (offsetMs < 0L || maxGapMs < 0L || maxAgeMs < 0L) return ""
        val eligible = fragments.filter { it.startMs <= offsetMs }
        if (eligible.isEmpty()) return ""
        val latest = eligible.last()
        val selected = ArrayList<Fragment>()
        selected.add(latest)
        for (index in eligible.size - 2 downTo 0) {
            val candidate = eligible[index]
            val next = selected.first()
            val gap = (next.startMs - candidate.endMs).coerceAtLeast(0L)
            if (gap > maxGapMs) break
            selected.add(0, candidate)
        }

        // Consume all eligible fragments, not just the selected group, so
        // stale earlier turns cannot leak into a future delegation.
        val eligibleIds = eligible.mapTo(HashSet()) { it.eventId }
        val remaining = fragments.filterNot { it.eventId in eligibleIds }
        fragments.clear()
        fragments.addAll(remaining)
        charCount = fragments.sumOf { it.delta.length }

        if (offsetMs - latest.endMs > maxAgeMs) return ""
        return selected.joinToString(separator = "") { it.delta }.trim()
    }

    /**
     * Non-consuming snapshot of the latest contiguous utterance ending near
     * the supplied transcript offset. Used for local stop-word detection while
     * a delegated phone task is active, even if the model does not delegate it.
     */
    @Synchronized
    fun snapshotLatestUtteranceThrough(
        offsetMs: Long,
        maxGapMs: Long = 2_500L,
        maxAgeMs: Long = 8_000L
    ): String {
        if (offsetMs < 0L || maxGapMs < 0L || maxAgeMs < 0L) return ""
        val eligible = fragments.filter { it.startMs <= offsetMs }
        if (eligible.isEmpty()) return ""
        val latest = eligible.last()
        if (offsetMs - latest.endMs > maxAgeMs) return ""
        val selected = ArrayList<Fragment>()
        selected.add(latest)
        for (index in eligible.size - 2 downTo 0) {
            val candidate = eligible[index]
            val next = selected.first()
            val gap = (next.startMs - candidate.endMs).coerceAtLeast(0L)
            if (gap > maxGapMs) break
            selected.add(0, candidate)
        }
        return selected.joinToString(separator = "") { it.delta }.trim()
    }

    /** Snapshot recent transcript context without consuming the buffered fragments. */
    @Synchronized
    fun snapshotThrough(
        offsetMs: Long,
        maxAgeMs: Long = 30_000L,
        maxChars: Int = 800
    ): String {
        if (offsetMs < 0L || maxAgeMs < 0L || maxChars <= 0) return ""
        return fragments.asSequence()
            .filter { it.startMs <= offsetMs && offsetMs - it.endMs <= maxAgeMs }
            .joinToString(separator = "") { it.delta }
            .takeLast(maxChars)
            .trim()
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
