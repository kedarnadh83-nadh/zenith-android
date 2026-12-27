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

    private fun map(
        method: String,
        params: Map<String, Any?>,
        elements: List<LiveElementTarget>,
        frameWidth: Int = 100,
        frameHeight: Int = 100,
        displayWidth: Int = 100,
        displayHeight: Int = 100
    ) = ZenithLiveCommandMapper.map(
        method, params, elements, frameWidth, frameHeight, displayWidth, displayHeight
    )

    @Test
    fun clickMapsToSmallestEligibleAccessibilityTarget() {
        val elements = listOf(
            target(1, 0, 0, 300, 300),
            target(2, 40, 40, 120, 120),
            target(3, 45, 45, 115, 115, enabled = false),
            target(4, 45, 45, 115, 115, password = true)
        )
        assertEquals(
            AgentAction.Tap(2),
            map("click", mapOf("x" to 80, "y" to 80, "mouse_button" to "left"), elements, 400, 400, 400, 400)
        )
    }

    @Test
    fun scalesEncodedFrameCoordinatesIntoDisplayCoordinates() {
        val elements = listOf(target(7, 40, 40, 120, 120))
        assertEquals(
            AgentAction.Tap(7),
            map(
                "click", mapOf("x" to 160, "y" to 160, "mouse_button" to "left"),
                elements, frameWidth = 800, frameHeight = 1600,
                displayWidth = 400, displayHeight = 800
            )
        )
    }

    @Test
    fun rejectsRightClickAndOutOfBoundsCoordinates() {
        val elements = listOf(target(1, 0, 0, 100, 100))
        assertNull(map("click", mapOf("x" to 20, "y" to 20, "mouse_button" to "right"), elements))
        assertNull(map("click", mapOf("x" to 100, "y" to 20, "mouse_button" to "left"), elements))
    }

    @Test
    fun rejectsMissingOrNonIntegralCoordinatesAndUnmatchedTargets() {
        val elements = listOf(target(1, 0, 0, 50, 50))
        assertNull(map("click", mapOf("x" to 1.5, "y" to 20, "mouse_button" to "left"), elements))
        assertNull(map("click", mapOf("x" to 80, "y" to 80, "mouse_button" to "left"), elements))
    }

    @Test
    fun textMapsOnlyWithinExistingInputLimit() {
        assertEquals(AgentAction.TypeFocused("hello"), map("type_text", mapOf("text" to "hello"), emptyList()))
        assertNull(map("type_text", mapOf("text" to "  "), emptyList()))
        assertNull(map("type_text", mapOf("text" to "x".repeat(501)), emptyList()))
    }

    @Test
    fun rejectsUnsupportedRpcMethodsAndInvalidFrameSizes() {
        assertNull(map("drag", emptyMap(), emptyList()))
        assertNull(map("press_key", mapOf("key" to "ctrl+a"), emptyList()))
        assertNull(map("click", mapOf("x" to 1, "y" to 1), emptyList(), frameWidth = 0))
    }
}
