package com.zenith.agent.safety

import com.zenith.agent.UiNodeItem

enum class SafetyDecision {
    ALLOW,
    PAUSE
}

data class SafetyResult(
    val decision: SafetyDecision,
    val reason: String = ""
) {
    val allowed: Boolean get() = decision == SafetyDecision.ALLOW

    companion object {
        fun allow() = SafetyResult(SafetyDecision.ALLOW)
        fun pause(reason: String) = SafetyResult(SafetyDecision.PAUSE, reason)
    }
}

/**
 * Local safety gate. AI output is always treated as an untrusted suggestion.
 * Sensitive actions are paused for the user; the app never auto-confirms them.
 */
object ZenithSafetyController {

    private val protectedPackageFragments = listOf(
        "wallet", "phonepe", "paytm", "mobikwik", "freecharge",
        "bank", "banking", "upi", "bhim", "cred"
    )

    private val sensitiveControlPatterns = listOf(
        Regex("\\b(pay|payment|pay now|make payment)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(buy|purchase|checkout|place order|confirm order|confirm purchase)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(send|transfer|withdraw|deposit)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(delete|remove|erase|discard|empty trash)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(publish|post|share|submit|confirm)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(cancel subscription|unsubscribe|book now)\\b", RegexOption.IGNORE_CASE)
    )

    private val sensitiveFieldPatterns = listOf(
        Regex("\\b(password|passcode|pin|otp|one time password|verification code)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(cvv|cvc|card number|credit card|debit card)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(bank account|account number|routing number|upi id|ifsc)\\b", RegexOption.IGNORE_CASE)
    )

    fun isProtectedPackage(packageName: String): Boolean {
        val normalized = packageName.lowercase()
        return protectedPackageFragments.any { normalized.contains(it.trim()) }
    }

    fun isSensitiveControl(label: String, viewId: String = ""): Boolean {
        val combined = "$label $viewId"
        return sensitiveControlPatterns.any { it.containsMatchIn(combined) }
    }

    fun evaluateTap(item: UiNodeItem, packageName: String): SafetyResult {
        if (isProtectedPackage(packageName) || isProtectedPackage(item.packageName)) {
            return SafetyResult.pause("Protected app")
        }
        if (!item.enabled || !item.clickable || item.password) {
            return SafetyResult.pause("Control is not safe to activate")
        }
        if (isSensitiveControl(item.label, item.viewId)) {
            return SafetyResult.pause("Sensitive action requires your direct action")
        }
        return SafetyResult.allow()
    }

    fun evaluateType(item: UiNodeItem, text: String, packageName: String): SafetyResult {
        if (isProtectedPackage(packageName) || isProtectedPackage(item.packageName)) {
            return SafetyResult.pause("Protected app")
        }
        if (!item.enabled || !item.editable || item.password) {
            return SafetyResult.pause("Field is not safe to edit")
        }
        if (sensitiveFieldPatterns.any { it.containsMatchIn(item.label) }) {
            return SafetyResult.pause("Sensitive field is blocked")
        }
        if (text.isBlank() || text.length > 500) {
            return SafetyResult.pause("Text is empty or too long")
        }
        return SafetyResult.allow()
    }

    fun evaluateAppLaunch(packageName: String): SafetyResult =
        if (isProtectedPackage(packageName)) {
            SafetyResult.pause("Protected app")
        } else {
            SafetyResult.allow()
        }
}
