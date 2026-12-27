package com.zenith.agent.live

import com.zenith.agent.AgentAction
import com.zenith.agent.UiNodeItem
import org.json.JSONObject

/**
 * Converts the deliberately small, safe subset of Joyride device RPCs into
 * existing ZENITH actions. This class never dispatches gestures or edits UI.
 * The caller must pass the returned action through ZenithAgentEngine's normal
 * safety, fresh-target matching, execution and verification path.
 */
object ZenithLiveCommandMapper {
    fun map(
        method: String,
        params: JSONObject,
        elements: List<UiNodeItem>,
        displayWidth: Int,
        displayHeight: Int
    ): AgentAction? {
        if (displayWidth <= 0 || displayHeight <= 0) return null

        return when (method) {
            "click" -> {
                if (params.optString("mouse_button", "left") != "left") return null
                val x = exactInt(params, "x") ?: return null
                val y = exactInt(params, "y") ?: return null
                if (x !in 0 until displayWidth || y !in 0 until displayHeight) return null

                val target = elements.asSequence()
                    .filter { it.enabled && it.clickable && !it.password && it.bounds.contains(x, y) }
                    .minByOrNull { it.bounds.width().toLong() * it.bounds.height().toLong() }
                    ?: return null
                AgentAction.Tap(target.id)
            }

            "type_text" -> {
                val text = params.opt("text") as? String ?: return null
                if (text.isBlank() || text.length > 500) return null
                AgentAction.TypeFocused(text)
            }

            // Drag, key chords, hold/release, annotations and unknown RPCs are
            // intentionally rejected until they have explicit ZENITH actions
            // and equivalent safety/verification coverage.
            else -> null
        }
    }

    private fun exactInt(params: JSONObject, key: String): Int? {
        val value = params.opt(key) as? Number ?: return null
        val number = value.toDouble()
        if (!number.isFinite() || number % 1.0 != 0.0 ||
            number < Int.MIN_VALUE.toDouble() || number > Int.MAX_VALUE.toDouble()
        ) return null
        return number.toInt()
    }
}
