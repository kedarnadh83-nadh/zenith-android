package com.zenith.agent

import android.graphics.Rect

/**
 * A visible item discovered from the active accessibility window.
 * Bounds are screen coordinates; only clickable/editable items may be acted on.
 */
data class UiNodeItem(
    val id: Int,
    val label: String,
    val viewId: String,
    val clickable: Boolean,
    val editable: Boolean,
    val bounds: Rect,
    val packageName: String = "",
    val className: String = "",
    val enabled: Boolean = true,
    val focusable: Boolean = false,
    val scrollable: Boolean = false,
    val selected: Boolean = false,
    val password: Boolean = false,
    val focused: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean = false
)

sealed class AgentAction {
    data class Tap(val id: Int) : AgentAction()
    data class Type(val id: Int, val text: String) : AgentAction()
    data class Scroll(val direction: String) : AgentAction()
    data class OpenApp(val appName: String) : AgentAction()
    data class OpenUrl(val url: String) : AgentAction()
    data class OpenSettings(val section: String) : AgentAction()
    data class OpenSystemPanel(val panel: String) : AgentAction()
    data class AdjustVolume(val command: String) : AgentAction()
    data class MediaControl(val command: String) : AgentAction()
    object ReadScreen : AgentAction()
    object TakeScreenshot : AgentAction()
    data class SpeakDeviceInfo(val kind: String) : AgentAction()
    object Back : AgentAction()
    object Home : AgentAction()
    object Submit : AgentAction()
    data class TypeFocused(val text: String) : AgentAction()
    data class Search(val query: String) : AgentAction()
    data class SearchInApp(val appName: String, val query: String) : AgentAction()
    data class ComposeSms(val phoneNumber: String, val message: String) : AgentAction()
    data class ComposeSmsToContact(val contactName: String, val message: String) : AgentAction()
    data class Done(val summary: String) : AgentAction()
}
