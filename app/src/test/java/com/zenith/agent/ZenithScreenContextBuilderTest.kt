package com.zenith.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZenithScreenContextBuilderTest {
    private fun node(
        label: String,
        clickable: Boolean = false,
        editable: Boolean = false,
        enabled: Boolean = true,
        focusable: Boolean = false,
        scrollable: Boolean = false,
        selected: Boolean = false,
        password: Boolean = false,
        focused: Boolean = false,
        checkable: Boolean = false
    ) = ZenithScreenContextBuilder.Signals(
        label, clickable, editable, enabled, focusable, scrollable,
        selected, password, focused, checkable
    )

    @Test
    fun focusedEditableFieldsRankAboveDecorativeLabels() {
        val nodes = listOf(
            node("Welcome to the app"),
            node("Search", editable = true, enabled = true, focused = true),
            node("Footer text")
        )
        assertEquals(listOf(0, 1, 2), ZenithScreenContextBuilder.selectIndices(nodes))
    }

    @Test
    fun passwordFieldsAndEmptyDecorativeNodesAreExcluded() {
        val nodes = listOf(
            node("Password", editable = true, password = true),
            node("", enabled = false),
            node("Open settings", clickable = true)
        )
        assertEquals(listOf(2), ZenithScreenContextBuilder.selectIndices(nodes))
    }

    @Test
    fun selectionIsBoundedAndKeepsOriginalOrderAmongSelectedNodes() {
        val nodes = listOf(
            node("First button", clickable = true),
            node("Focused field", editable = true, focused = true),
            node("Second button", clickable = true),
            node("Third button", clickable = true)
        )
        val selected = ZenithScreenContextBuilder.selectIndices(nodes, limit = 2)
        assertEquals(listOf(0, 1), selected)
        assertTrue(selected.size <= 2)
    }

    @Test
    fun focusedAndEditableSignalsIncreasePriority() {
        val ordinary = ZenithScreenContextBuilder.priority(node("Field"))
        val editable = ZenithScreenContextBuilder.priority(node("Field", editable = true))
        val focused = ZenithScreenContextBuilder.priority(
            node("Field", editable = true, focused = true)
        )
        assertTrue(editable > ordinary)
        assertTrue(focused > editable)
    }

    @Test
    fun classifiesSearchScreensFromControlMetadata() {
        val nodes = listOf(node("EditText", editable = true))
        assertEquals(
            "SEARCH",
            ZenithScreenContextBuilder.inferScreenKind(
                listOf(
                    ZenithScreenContextBuilder.Signals(
                        "EditText", false, true, true, true, false,
                        false, false, true, false, "com.example:id/search_src_text"
                    )
                )
            )
        )
    }

    @Test
    fun identifiesConfirmationScreensBeforeGenericForms() {
        val signals = listOf(
            node("Message", editable = true),
            node("Confirm", clickable = true)
        )
        assertEquals("DIALOG_OR_CONFIRMATION", ZenithScreenContextBuilder.inferScreenKind(signals))
    }

    @Test
    fun excludesPasswordLabelsWhenInferringScreenKind() {
        val signals = listOf(node("Search", editable = true, password = true))
        assertEquals("GENERAL_CONTENT", ZenithScreenContextBuilder.inferScreenKind(signals))
    }

    @Test
    fun mapsControlCoordinatesToClearScreenRegions() {
        assertEquals("top-start", ZenithScreenContextBuilder.positionHint(0.1f, 0.1f))
        assertEquals("middle-center", ZenithScreenContextBuilder.positionHint(0.5f, 0.5f))
        assertEquals("bottom-end", ZenithScreenContextBuilder.positionHint(0.9f, 0.9f))
    }

    @Test
    fun clampsRegionClassificationAtScreenEdges() {
        assertEquals("top-start", ZenithScreenContextBuilder.positionHint(-0.2f, -0.1f))
        assertEquals("bottom-end", ZenithScreenContextBuilder.positionHint(1.2f, 1.1f))
    }
}
