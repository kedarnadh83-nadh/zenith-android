package com.zenith.agent

/**
 * Chooses the most useful visible nodes for the AI prompt while preserving
 * their original accessibility IDs and visual reading order.
 */
internal object ZenithScreenContextBuilder {
    const val DEFAULT_NODE_LIMIT = 55

    data class Signals(
        val label: String,
        val clickable: Boolean,
        val editable: Boolean,
        val enabled: Boolean,
        val focusable: Boolean,
        val scrollable: Boolean,
        val selected: Boolean,
        val password: Boolean,
        val focused: Boolean,
        val checkable: Boolean,
        val metadata: String = ""
    )

    fun priority(node: Signals): Int {
        if (node.password) return Int.MIN_VALUE
        val hasAction = node.clickable || node.editable || node.scrollable
        if (node.label.isBlank() && !hasAction) return 0
        var score = if (node.label.isNotBlank()) 10 else 0
        if (node.enabled) score += 3
        if (node.focusable) score += 5
        if (node.scrollable) score += 12
        if (node.checkable) score += 14
        if (node.selected) score += 18
        if (node.clickable) score += 28
        if (node.editable) score += 42
        if (node.focused) score += 50
        return score
    }

    fun selectIndices(nodes: List<Signals>, limit: Int = DEFAULT_NODE_LIMIT): List<Int> {
        if (limit <= 0 || nodes.isEmpty()) return emptyList()
        return nodes.indices
            .filter { priority(nodes[it]) > 0 }
            .sortedWith(compareByDescending<Int> { priority(nodes[it]) }.thenBy { it })
            .take(limit)
            .sorted()
    }

    fun inferScreenKind(nodes: List<Signals>): String {
        val metadata = nodes.asSequence().filterNot { it.password }
            .map { (it.label + " " + it.metadata).lowercase() }.joinToString(" ")
        val hasEditable = nodes.any { it.editable && !it.password }
        val hasScrollable = nodes.any { it.scrollable }
        val dialogWords = listOf("confirm", "cancel", "allow", "deny", "discard")
        val isDialog = dialogWords.any { metadata.contains(it) }
        return when {
            metadata.contains("search") || metadata.contains("query") -> "SEARCH"
            isDialog -> "DIALOG_OR_CONFIRMATION"
            hasEditable -> "FORM_OR_TEXT_ENTRY"
            hasScrollable -> "SCROLLABLE_CONTENT"
            else -> "GENERAL_CONTENT"
        }
    }

    fun buildOverview(elements: List<UiNodeItem>): String {
        val signals = elements.map {
            Signals(it.label, it.clickable, it.editable, it.enabled, it.focusable,
                it.scrollable, it.selected, it.password, it.focused, it.checkable,
                "${it.viewId} ${it.className}")
        }
        val safe = signals.filterNot { it.password }
        val kind = inferScreenKind(signals)
        val interactive = safe.count { it.enabled && (it.clickable || it.editable) }
        val focused = safe.firstOrNull { it.focused }?.label?.take(80) ?: "none"
        return "Screen interpretation: $kind; visible=${elements.size}; interactive=$interactive; " +
            "scrollable=${safe.count { it.scrollable }}; focused=$focused"
    }

    fun positionHint(xFraction: Float, yFraction: Float): String {
        fun horizontal(value: Float): String = when {
            value < 0.34f -> "start"
            value > 0.66f -> "end"
            else -> "center"
        }
        val vertical = when {
            yFraction < 0.34f -> "top"
            yFraction > 0.66f -> "bottom"
            else -> "middle"
        }
        return vertical + "-" + horizontal(xFraction)
    }
    fun buildElementList(elements: List<UiNodeItem>, limit: Int = DEFAULT_NODE_LIMIT): String {
        val signals = elements.map {
            Signals(
                label = it.label,
                clickable = it.clickable,
                editable = it.editable,
                enabled = it.enabled,
                focusable = it.focusable,
                scrollable = it.scrollable,
                selected = it.selected,
                password = it.password,
                focused = it.focused,
                checkable = it.checkable,
                metadata = "${it.viewId} ${it.className}"
            )
        }
        val selected = selectIndices(signals, limit)
        val screenWidth = elements.maxOfOrNull { it.bounds.right }?.coerceAtLeast(1) ?: 1
        val screenHeight = elements.maxOfOrNull { it.bounds.bottom }?.coerceAtLeast(1) ?: 1
        return buildString {
            append("Prioritized visible elements: ${selected.size} of ${elements.size} (password fields excluded)\n")
            selected.forEach { index ->
                val node = elements[index]
                val position = positionHint(\n                    node.bounds.exactCenterX() / screenWidth.toFloat(),\n                    node.bounds.exactCenterY() / screenHeight.toFloat()\n                )
                append(
                    "${node.id}: ${node.label} (position=$position, class=${node.className}, viewId=${node.viewId}, " +
                        "clickable=${node.clickable}, editable=${node.editable}, enabled=${node.enabled}, " +
                        "scrollable=${node.scrollable}, selected=${node.selected}, focused=${node.focused}, " +
                        "checkable=${node.checkable}, checked=${node.checked}, bounds=${node.bounds.flattenToString()})\n"
                )
            }
        }
    }
}
