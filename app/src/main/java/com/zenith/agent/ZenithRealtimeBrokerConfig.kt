package com.zenith.agent

import java.net.URI

data class ZenithRealtimeBrokerConfig private constructor(
    val endpoint: String,
    val token: String
) {
    companion object {
        fun parse(rawEndpoint: String, rawToken: String): ZenithRealtimeBrokerConfig? {
            val endpoint = rawEndpoint.trim()
            val token = rawToken.trim()
            if (endpoint.isEmpty() || endpoint.length > 2048 || token.length !in 32..512) return null
            val uri = runCatching { URI(endpoint) }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true) ||
                uri.host.isNullOrBlank() || uri.rawUserInfo != null ||
                uri.rawQuery != null || uri.rawFragment != null ||
                uri.path?.trimEnd('/') != "/api/session"
            ) return null
            return ZenithRealtimeBrokerConfig(endpoint, token)
        }
    }
}
