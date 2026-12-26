package com.zenith.agent

/**
 * Re-identifies a planned control in a fresh accessibility snapshot.
 *
 * Accessibility IDs are regenerated during each tree traversal, so they are
 * useful only inside the snapshot that produced them. Prefer stable resource
 * identity and reject ambiguous matches instead of tapping a guess.
 */
internal object ZenithUiTargetMatcher {

    fun findTapTarget(target: UiNodeItem, current: List<UiNodeItem>): UiNodeItem? =
        findEquivalent(target, current) { it.clickable && it.enabled }

    fun findEditableTarget(target: UiNodeItem, current: List<UiNodeItem>): UiNodeItem? =
        findEquivalent(target, current) { it.editable && it.enabled && !it.password }

    private fun findEquivalent(
        target: UiNodeItem,
        current: List<UiNodeItem>,
        eligible: (UiNodeItem) -> Boolean
    ): UiNodeItem? {
        if (target.password || !eligible(target)) return null
        val candidates = current.filter { candidate ->
            eligible(candidate) &&
                !candidate.password &&
                candidate.packageName == target.packageName &&
                candidate.label == target.label &&
                candidate.className == target.className &&
                if (target.viewId.isNotBlank()) {
                    candidate.viewId == target.viewId
                } else {
                    candidate.viewId.isBlank() && sameBounds(candidate.bounds, target.bounds)
                }
        }
        return candidates.singleOrNull()
    }

    private fun sameBounds(first: android.graphics.Rect, second: android.graphics.Rect): Boolean =
        first.left == second.left && first.top == second.top &&
            first.right == second.right && first.bottom == second.bottom
}
