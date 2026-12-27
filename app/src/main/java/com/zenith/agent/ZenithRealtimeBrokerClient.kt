package com.zenith.agent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection

data class ZenithLiveSessionAnswer(
    val sessionId: String,
    val sdp: String
)

/**
 * Authenticated HTTPS client for ZENITH's own GPT-Live broker.
 * It never sends the provider project key from Android.
 */
class ZenithRealtimeBrokerClient(context: Context) {
    private val appContext = context.applicationContext

    suspend fun createAnswer(localSdp: String): ZenithLiveSessionAnswer =
        withContext(Dispatchers.IO) {
            require(localSdp.startsWith("v=0") && localSdp.length in 1..(64 * 1024)) {
                "Invalid local SDP offer"
            }
            val prefs = appContext.getSharedPreferences("zenith_prefs", Context.MODE_PRIVATE)
            val endpoint = prefs.getString("live_broker_url", "").orEmpty().trim()
            val token = ZenithSecretStore(appContext).getBrokerToken()
            val uri = runCatching { URI(endpoint) }.getOrNull()
            require(uri?.scheme?.equals("https", ignoreCase = true) == true &&
                !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
                uri.rawQuery == null && uri.rawFragment == null
            ) { "A valid HTTPS live broker URL is required" }
            require(token.length >= 32) { "Live broker access token is not configured" }

            val connection = URL(endpoint).openConnection() as HttpsURLConnection
            try {
                connection.requestMethod = "POST"
                connection.connectTimeout = 10_000
                connection.readTimeout = 20_000
                connection.doOutput = true
                connection.setRequestProperty("Authorization", "Bearer " + token)
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setRequestProperty("Accept", "application/json")
                val body = JSONObject().put("sdp", localSdp).toString().toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
                val status = connection.responseCode
                if (status != 201) {
                    throw IllegalStateException(
                        when (status) {
                            401 -> "Live broker authentication failed"
                            429 -> "Live session limit reached"
                            503 -> "Live broker is not configured"
                            else -> "Live broker request failed ($status)"
                        }
                    )
                }
                val bytes = connection.inputStream.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (output.size() + count > 128 * 1024) {
                            throw IllegalStateException("Live broker answer is too large")
                        }
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                }
                val json = JSONObject(String(bytes, Charsets.UTF_8))
                val sessionId = json.getJSONObject("session").getString("id")
                val answerSdp = json.getJSONObject("transport").getString("sdp")
                require(sessionId.isNotBlank() && sessionId.length <= 256 &&
                    answerSdp.startsWith("v=0") && answerSdp.length <= 128 * 1024
                ) { "Live broker returned an invalid session answer" }
                ZenithLiveSessionAnswer(sessionId, answerSdp)
            } finally {
                connection.disconnect()
            }
        }
}
