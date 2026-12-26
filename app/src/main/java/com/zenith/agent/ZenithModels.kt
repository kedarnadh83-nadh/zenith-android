package com.zenith.agent

import android.graphics.Rect

data class UiNodeItem(
    val id: Int,
    val label: String,
    val viewId: String,
    val clickable: Boolean,
    val editable: Boolean,
    val bounds: Rect
)

sealed class AgentAction {
    data class Tap(val id: Int) : AgentAction()
    data class Type(val id: Int, val text: String) : AgentAction()
    data class Scroll(val direction: String) : AgentAction()
    data class OpenApp(val appName: String) : AgentAction()
    object Back : AgentAction()
    object Home : AgentAction()
    data class Done(val summary: String) : AgentAction()
}
