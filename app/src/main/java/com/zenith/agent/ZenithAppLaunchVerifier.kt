package com.zenith.agent

/**
 * Confirms that an app launch reached the exact requested package.
 * A generic screen change is not enough to claim that the requested app opened.
 */
internal object ZenithAppLaunchVerifier {
    fun isExpectedPackage(expectedPackage: String?, actualPackage: String): Boolean =
        !expectedPackage.isNullOrBlank() &&
            actualPackage.isNotBlank() &&
            actualPackage == expectedPackage
}
