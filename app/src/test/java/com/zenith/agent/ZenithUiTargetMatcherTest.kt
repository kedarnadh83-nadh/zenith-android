package com.zenith.agent

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ZenithUiTargetMatcherTest {
    private fun item(
        id: Int,
        label: String = "Continue",
        viewId: String = "com.example:id/continue",
        bounds: Rect = Rect(10, 20, 110, 70),
        clickable: Boolean = true,
        editable: Boolean = false,
        packageName: String = "com.example",
        className: String = "android.widget.Button",
        password: Boolean = false
    ) = UiNodeItem(
        id = id,
        label = label,
        viewId = viewId,
        clickable = clickable,
        editable = editable,
        bounds = bounds,
        packageName = packageName,
        className = className,
        password = password
    )

    @Test
    fun matchesSameControlWhenTraversalIdsChange() {
        val planned = item(id = 4)
        val current = item(id = 19, bounds = Rect(12, 22, 112, 72))
        assertSame(current, ZenithUiTargetMatcher.findTapTarget(planned, listOf(current)))
    }

    @Test
    fun rejectsAmbiguousStableIdentities() {
        val planned = item(id = 4)
        val first = item(id = 19)
        val second = item(id = 20)
        assertNull(ZenithUiTargetMatcher.findTapTarget(planned, listOf(first, second)))
    }

    @Test
    fun rejectsChangedLabelsInsteadOfGuessing() {
        val planned = item(id = 4)
        val changed = item(id = 19, label = "Delete")
        assertNull(ZenithUiTargetMatcher.findTapTarget(planned, listOf(changed)))
    }

    @Test
    fun fallsBackToExactBoundsOnlyWhenResourceIdIsUnavailable() {
        val planned = item(id = 4, viewId = "")
        val current = item(id = 19, viewId = "")
        assertEquals(current, ZenithUiTargetMatcher.findTapTarget(planned, listOf(current)))
    }

    @Test
    fun rejectsPasswordOrNonEditableTargets() {
        val planned = item(id = 4, clickable = false, editable = true, password = true)
        assertNull(ZenithUiTargetMatcher.findEditableTarget(planned, listOf(planned)))
    }

    @Test
    fun requiresEditableCandidateForTyping() {
        val planned = item(id = 4, clickable = false, editable = true)
        val button = item(id = 19, clickable = true, editable = false)
        assertNull(ZenithUiTargetMatcher.findEditableTarget(planned, listOf(button)))
    }
}
