package com.zenith.agent

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Short-lived text-to-speech session for an explicitly requested screen readout.
 * The engine is always stopped and released after completion, timeout, or cancellation.
 */
class ZenithSpeechOutput(context: Context) {
    private val appContext = context.applicationContext

    companion object {
        @Volatile private var activeStop: (() -> Unit)? = null

        /** Stops the current explicit read-aloud session, if one is active. */
        fun stopActive(): Boolean {
            val stop = activeStop ?: return false
            stop.invoke()
            return true
        }
    }

    suspend fun speak(text: String): Boolean {
        val safeText = text.trim().take(1400)
        if (safeText.isBlank()) return false

        return withTimeoutOrNull(30_000L) {
            suspendCancellableCoroutine { continuation ->
                var tts: TextToSpeech? = null
                val finished = AtomicBoolean(false)

                fun finish(success: Boolean) {
                    if (!finished.compareAndSet(false, true)) return
                    activeStop = null
                    runCatching { tts?.stop() }
                    runCatching { tts?.shutdown() }
                    if (continuation.isActive) continuation.resume(success)
                }

                continuation.invokeOnCancellation {
                    activeStop = null
                    runCatching { tts?.stop() }
                    runCatching { tts?.shutdown() }
                }

                activeStop = { finish(true) }
                tts = TextToSpeech(appContext) { status ->
                    val engine = tts
                    if (!continuation.isActive) {
                        runCatching { engine?.shutdown() }
                        return@TextToSpeech
                    }
                    if (status != TextToSpeech.SUCCESS || engine == null) {
                        finish(false)
                        return@TextToSpeech
                    }

                    val languageResult = engine.setLanguage(Locale.getDefault())
                    if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
                        languageResult == TextToSpeech.LANG_NOT_SUPPORTED
                    ) {
                        finish(false)
                        return@TextToSpeech
                    }

                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit
                        override fun onDone(utteranceId: String?) = finish(true)
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) = finish(false)
                        override fun onError(utteranceId: String?, errorCode: Int) = finish(false)
                    })

                    val result = engine.speak(
                        safeText,
                        TextToSpeech.QUEUE_FLUSH,
                        Bundle(),
                        "zenith-screen-read"
                    )
                    if (result == TextToSpeech.ERROR) finish(false)
                }
            }
        } ?: false
    }
}
