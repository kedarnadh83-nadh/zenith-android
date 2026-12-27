package com.zenith.agent.live

import android.graphics.Rect
import com.zenith.agent.AgentAction
import com.zenith.agent.UiNodeItem
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZenithLiveCommandMapperTest {
    private fun node(
        id: Int,
        bounds: Rect,
        clickable: Boolean = true,
        enabled: Boolean = true,
        password: Boolean = false
    ) = UiNodeItem(
        id = id,
        label = "control $id",
        viewId = "",
        clickable = clickable,
        editable = false,
        bounds = bounds,
        enabled = enabled,
        password = password
    )

    @Test
    fun clickMapsToSmallestEligibleFreshAccessibilityTarget() {
        val elements = listOf(
            node(1, Rect(0, 0, 300, 300)),
            node(2, Rect(40, 40, 120, 120)),
            node(3, Rect(45, 45, 115, 115), enabled = false),
            node(4, Rect(45, 45, 115, 115), password = true)
        )
        val action = ZenithLiveCommandMapper.map(
            "click", JSONObject().put("x", 80).put("y", 80).put("mouse_button", "left"),
            elements, 400, 800
        )
        assertEquals(AgentAction.Tap(2), action)
    }

    @Test
    fun rejectsRightClickAndOutOfBoundsCoordinates() {
        val target = listOf(node(1, Rect(0, 0, 100, 100)))
        assertNull(
            ZenithLiveCommandMapper.map(
                "click", JSONObject().put("x", 20).put("y", 20).put("mouse_button", "right"),
                target, 100, 100
            )
        )
        assertNull(
            ZenithLiveCommandMapper.map(
                "click", JSONObject().put("x", 100).put("y", 20).put("mouse_button", "left"),
                target, 100, 100
            )
        )
    }

    @Test
    fun rejectsMissingOrNonIntegralCoordinatesAndUnmatchedTargets() {
        val target = listOf(node(1, Rect(0, 0, 50, 50)))
        assertNull(
            ZenithLiveCommandMapper.map(
                "click", JSONObject().put("x", 1.5).put("y", 20).put("mouse_button", "left"),
                target, 100, 100
            )
        )
        assertNull(
            ZenithLiveCommandMapper.map(
                "click", JSONObject().put("x", 80).put("y", 80).put("mouse_button", "left"),
                target, 100, 100
            )
        )
    }

    @Test
    fun textMapsOnlyWithinExistingInputLimit() {
        assertEquals(
            AgentAction.TypeFocused("hello"),
            ZenithLiveCommandMapper.map(
                "type_text", JSONObject().put("text", "hello"), emptyList(), 100, 100
            )
        )
        assertNull(
            ZenithLiveCommandMapper.map(
                "type_text", JSONObject().put("text", "  "), emptyList(), 100, 100
            )
        )
        assertNull(
            ZenithLiveCommandMapper.map(
                "type_text", JSONObject().put("text", "x".repeat(501)), emptyList(), 100, 100
            )
        )
    }

    @Test
    fun rejectsUnsupportedRpcMethods() {
        assertNull(
            ZenithLiveCommandMapper.map(
                "drag", JSONObject(), emptyList(), 100, 100
            )
        )
        assertNull(
            ZenithLiveCommandMapper.map(
                "press_key", JSONObject().put("key", "ctrl+a"), emptyList(), 100, 100
            )
        )
    }
}
