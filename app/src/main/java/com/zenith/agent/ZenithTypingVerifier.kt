package com.zenith.agent

/**
 * Confirms dictated text appeared in the currently focused, editable,
 * non-password field rather than somewhere else on the screen.
 */
internal object ZenithTypingVerifier {
    data class Field(
        val label: String,
        val editable: Boolean,
        val focused: Boolean,
        val password: Boolean
    )

    fun wasTypedIntoFocusedField(fields: List<Field>, text: String): Boolean {
        if (text.isBlank()) return false
        return fields.any { field ->
            field.editable &&
                field.focused &&
                !field.password &&
                field.label.contains(text.take(80), ignoreCase = true)
        }
    }

    fun wasTypedIntoFocusedField(elements: List<UiNodeItem>, text: String): Boolean =
        wasTypedIntoFocusedField(
            elements.map { Field(it.label, it.editable, it.focused, it.password) },
            text
        )
}
