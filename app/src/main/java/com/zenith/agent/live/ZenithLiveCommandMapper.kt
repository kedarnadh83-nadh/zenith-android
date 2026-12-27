package com.zenith.agent.live

import com.zenith.agent.AgentAction

/**
 * Plain JVM snapshot of an accessibility target. Keeping Android Rect and
 * JSONObject out of this mapper makes the protocol rules independently testable.
 */
data class LiveElementTarget(
    val id: Int,
    val clickable: Boolean,
    val enabled: Boolean,
    val password: Boolean,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

/**
 * Converts the deliberately small, safe subset of Joyride device RPCs into
 * existing ZENITH actions. Pointer coordinates are in encoded-frame pixels;
 * accessibility bounds are in physical display pixels.
 */
object ZenithLiveCommandMapper {
    fun map(
        method: String,
        params: Map<String, Any?>,
        elements: List<LiveElementTarget>,
        frameWidth: Int,
        frameHeight: Int,
        displayWidth: Int,
        displayHeight: Int
    ): AgentAction? {
        if (frameWidth <= 0 || frameHeight <= 0 ||
            displayWidth <= 0 || displayHeight <= 0
        ) return null

        return when (method) {
            "click" -> {
                if ((params["mouse_button"] as? String ?: "left") != "left") return null
                val frameX = exactInt(params["x"]) ?: return null
                val frameY = exactInt(params["y"]) ?: return null
                if (frameX !in 0 until frameWidth || frameY !in 0 until frameHeight) return null

                // Match Joyride's frame-to-screen scaling so reduced-resolution
                // video frames still target the correct Android accessibility node.
                val x = (frameX.toLong() * displayWidth / frameWidth)
                    .toInt().coerceIn(0, displayWidth - 1)
                val y = (frameY.toLong() * displayHeight / frameHeight)
                    .toInt().coerceIn(0, displayHeight - 1)

                val target = elements.asSequence()
                    .filter {
                        it.enabled && it.clickable && !it.password &&
                            x >= it.left && x < it.right && y >= it.top && y < it.bottom
                    }
                    .minByOrNull {
                        (it.right - it.left).coerceAtLeast(0).toLong() *
                            (it.bottom - it.top).coerceAtLeast(0).toLong()
                    } ?: return null
                AgentAction.Tap(target.id)
            }

            "type_text" -> {
                val text = params["text"] as? String ?: return null
                if (text.isBlank() || text.length > 500) return null
                AgentAction.TypeFocused(text)
            }

            // Drag, key chords, hold/release, annotations and unknown RPCs are
            // intentionally rejected until they have explicit ZENITH actions
            // and equivalent safety/verification coverage.
            else -> null
        }
    }

    private fun exactInt(value: Any?): Int? {
        val number = value as? Number ?: return null
        val double = number.toDouble()
        if (!double.isFinite() || double % 1.0 != 0.0 ||
            double < Int.MIN_VALUE.toDouble() || double > Int.MAX_VALUE.toDouble()
        ) return null
        return double.toInt()
    }
}
