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
 * existing ZENITH actions. This class never dispatches gestures or edits UI.
 * The caller must pass the returned action through ZenithAgentEngine's normal
 * safety, fresh-target matching, execution and verification path.
 */
object ZenithLiveCommandMapper {
    fun map(
        method: String,
        params: Map<String, Any?>,
        elements: List<LiveElementTarget>,
        displayWidth: Int,
        displayHeight: Int
    ): AgentAction? {
        if (displayWidth <= 0 || displayHeight <= 0) return null

        return when (method) {
            "click" -> {
                if ((params["mouse_button"] as? String ?: "left") != "left") return null
                val x = exactInt(params["x"]) ?: return null
                val y = exactInt(params["y"]) ?: return null
                if (x !in 0 until displayWidth || y !in 0 until displayHeight) return null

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
