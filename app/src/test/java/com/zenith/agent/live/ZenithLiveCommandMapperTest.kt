package com.zenith.agent.live

import com.zenith.agent.AgentAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZenithLiveCommandMapperTest {
    private fun target(
        id: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        clickable: Boolean = true,
        enabled: Boolean = true,
        password: Boolean = false
    ) = LiveElementTarget(id, clickable, enabled, password, left, top, right, bottom)

    @Test
    fun clickMapsToSmallestEligibleFreshAccessibilityTarget() {
        val elements = listOf(
            target(1, 0, 0, 300, 300),
            target(2, 40, 40, 120, 120),
            target(3, 45, 45, 115, 115, enabled = false),
            target(4, 45, 45, 115, 115, password = true)
        )
        val action = ZenithLiveCommandMapper.map(
            "click", mapOf("x" to 80, "y" to 80, "mouse_button" to "left"),
            elements, 400, 800
        )
        assertEquals(AgentAction.Tap(2), action)
    }

    @Test
    fun rejectsRightClickAndOutOfBoundsCoordinates() {
        val target = listOf(target(1, 0, 0, 100, 100))
        assertNull(
            ZenithLiveCommandMapper.map(
                "click", mapOf("x" to 20, "y" to 20, "mouse_button" to "right"),
                target, 100, 100
            )
        )
        assertNull(
            ZenithLiveCommandMapper.map(
                "click", mapOf("x" to 100, "y" to 20, "mouse_button" to "left"),
                target, 100, 100
            )
        )
    }

    @Test
    fun rejectsMissingOrNonIntegralCoordinatesAndUnmatchedTargets() {
        val target = listOf(target(1, 0, 0, 50, 50))
        assertNull(
            ZenithLiveCommandMapper.map(
                "click", mapOf("x" to 1.5, "y" to 20, "mouse_button" to "left"),
                target, 100, 100
            )
        )
        assertNull(
            ZenithLiveCommandMapper.map(
                "click", mapOf("x" to 80, "y" to 80, "mouse_button" to "left"),
                target, 100, 100
            )
        )
    }

    @Test
    fun textMapsOnlyWithinExistingInputLimit() {
        assertEquals(
            AgentAction.TypeFocused("hello"),
            ZenithLiveCommandMapper.map("type_text", mapOf("text" to "hello"), emptyList(), 100, 100)
        )
        assertNull(
            ZenithLiveCommandMapper.map("type_text", mapOf("text" to "  "), emptyList(), 100, 100)
        )
        assertNull(
            ZenithLiveCommandMapper.map(
                "type_text", mapOf("text" to "x".repeat(501)), emptyList(), 100, 100
            )
        )
    }

    @Test
    fun rejectsUnsupportedRpcMethods() {
        assertNull(ZenithLiveCommandMapper.map("drag", emptyMap(), emptyList(), 100, 100))
        assertNull(
            ZenithLiveCommandMapper.map(
                "press_key", mapOf("key" to "ctrl+a"), emptyList(), 100, 100
            )
        )
    }
}
