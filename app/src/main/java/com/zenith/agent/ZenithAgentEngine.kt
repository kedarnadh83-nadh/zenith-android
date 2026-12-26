package com.zenith.agent

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class ZenithAgentEngine(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var recognizer: SpeechRecognizer? = null
    private var loopJob: Job? = null
    private val maxSteps = 12
    fun listenByVoice() {
        loopJob?.cancel()
        if (!isOnline()) {
            ZenithOverlayService.updateStatus("Offline")
            return
        }
        mainHandler.post {
            runCatching { recognizer?.destroy() }
            val googleService = ComponentName(
                "com.google.android.googlequicksearchbox",
                "com.google.android.voicesearch.serviceapi.GoogleRecognitionService"
            )
            recognizer = if (SpeechRecognizer.isRecognitionAvailable(context)) {
                SpeechRecognizer.createSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context, googleService)
            }

            recognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    ZenithOverlayService.updateStatus("Listening")
                }

                override fun onBeginningOfSpeech() {
                    ZenithOverlayService.updateStatus("Listening")
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val live = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                    if (!live.isNullOrEmpty()) {
                        ZenithOverlayService.updateStatus("Listening")
                    }
                }

                override fun onResults(results: Bundle?) {
                    val spoken = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                    if (!spoken.isNullOrEmpty()) {
                        runGoal(spoken)
                    } else {
                        ZenithOverlayService.updateStatus("Listening")
                    }
                }

                override fun onError(error: Int) {
                    val status = when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Allow mic"
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Offline"
                        else -> "Listening"
                    }
                    ZenithOverlayService.updateStatus(status)
                }

                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            ZenithOverlayService.updateStatus("Listening")
            runCatching { recognizer?.startListening(intent) }
                .onFailure { ZenithOverlayService.updateStatus("Listening") }
        }
    }
    fun runGoal(goal: String) {
        loopJob?.cancel()
        loopJob = scope.launch {
            if (!isOnline()) {
                ZenithOverlayService.updateStatus("Offline")
                return@launch
            }
            val prefs = context.getSharedPreferences("zenith_prefs", Context.MODE_PRIVATE)
            val endpoint = prefs.getString("api_url", "").orEmpty().trim()
            val apiKey = prefs.getString("api_key", "").orEmpty().trim()
            val model = prefs.getString("model", "gpt-4o-mini").orEmpty().trim()
            if (endpoint.isEmpty() || apiKey.isEmpty()) {
                ZenithOverlayService.updateStatus("Connect AI")
                return@launch
            }
            val service = ZenithAccessibilityService.instance
            if (service == null) {
                ZenithOverlayService.updateStatus("Enable access")
                return@launch
            }

            for (step in 1..maxSteps) {
                if (service.isProtectedScreen()) {
                    ZenithOverlayService.updateStatus("Paused")
                    return@launch
                }
                ZenithOverlayService.updateStatus("Thinking")
                val elements = service.readScreenElements()
                val screenshotB64 = if (elements.size < 3) captureBase64(service) else null
                val action = callModelEndpoint(endpoint, apiKey, model, goal, elements, screenshotB64)
                if (action == null) {
                    ZenithOverlayService.updateStatus("Retry")
                    return@launch
                }
                if (action is AgentAction.Done) {
                    ZenithOverlayService.updateStatus("Done")
                    return@launch
                }
                if (!executeAction(service, elements, action)) {
                    ZenithOverlayService.updateStatus("Paused")
                    return@launch
                }
                delay(750L)
            }
            ZenithOverlayService.updateStatus("Done")
        }
    }

    private fun isOnline(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } else {
            @Suppress("DEPRECATION")
            cm.activeNetworkInfo?.isConnected == true
        }
    }

    private fun captureBase64(service: ZenithAccessibilityService): String? {
        var encoded: String? = null
        val lock = Object()
        synchronized(lock) {
            service.captureVisualFallback { bmp ->
                if (bmp != null) {
                    val out = ByteArrayOutputStream()
                    bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 60, out)
                    encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                }
                synchronized(lock) { lock.notifyAll() }
            }
            lock.wait(2000L)
        }
        return encoded
    }
    private fun executeAction(
        service: ZenithAccessibilityService,
        elements: List<UiNodeItem>,
        action: AgentAction
    ): Boolean {
        return when (action) {
            is AgentAction.Tap -> {
                val target = elements.firstOrNull { it.id == action.id } ?: return false
                ZenithOverlayService.highlightBounds(target.bounds)
                if (service.isSensitiveLabel(target.label)) {
                    ZenithOverlayService.promptConfirm(target.label) {
                        service.tapBounds(target.bounds)
                    }
                    return false
                }
                service.tapBounds(target.bounds)
                true
            }
            is AgentAction.Type -> {
                val target = elements.firstOrNull { it.id == action.id } ?: return false
                ZenithOverlayService.highlightBounds(target.bounds)
                service.typeIntoBounds(target.bounds, action.text)
                true
            }
            is AgentAction.Scroll -> {
                service.scrollScreen(action.direction)
                true
            }
            is AgentAction.OpenApp -> {
                val pm = context.packageManager
                val pkg = pm.getInstalledApplications(0).firstOrNull {
                    pm.getApplicationLabel(it).toString().contains(action.appName, ignoreCase = true)
                }?.packageName
                pkg?.let {
                    pm.getLaunchIntentForPackage(it)?.let { launch ->
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(launch)
                    }
                }
                true
            }
            AgentAction.Back -> {
                service.performGlobalAction(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
                )
                true
            }
            AgentAction.Home -> {
                service.performGlobalAction(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
                )
                false
            }
            is AgentAction.Done -> true
        }
    }
    private fun callModelEndpoint(
        endpoint: String,
        apiKey: String,
        model: String,
        goal: String,
        elements: List<UiNodeItem>,
        screenshotB64: String?
    ): AgentAction? = runCatching {
        val listText = elements.joinToString("\n") {
            "${it.id}: ${it.label} (clickable=${it.clickable}, editable=${it.editable})"
        }
        val prompt = buildString {
            append("Goal: $goal\nScreen elements:\n$listText\n")
            append(
                "Reply with JSON only: " +
                    "{\"action\":\"tap|type|scroll|open_app|back|home|done\"," +
                    "\"id\":1,\"text\":\"\",\"direction\":\"down\",\"app\":\"\",\"summary\":\"Done\"}"
            )
        }
        val userContent: Any = if (screenshotB64 != null) {
            JSONArray()
                .put(JSONObject().put("type", "text").put("text", prompt))
                .put(
                    JSONObject()
                        .put("type", "image_url")
                        .put(
                            "image_url",
                            JSONObject().put("url", "data:image/jpeg;base64,$screenshotB64")
                        )
                )
        } else {
            prompt
        }
        val body = JSONObject().apply {
            put("model", model)
            put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", userContent)))
        }
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
        }
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val raw = conn.inputStream.bufferedReader().readText()
        val content = JSONObject(raw)
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
            .replace("```json", "")
            .replace("```", "")
            .trim()
        val json = JSONObject(content)
        when (json.optString("action")) {
            "tap" -> AgentAction.Tap(json.optInt("id"))
            "type" -> AgentAction.Type(json.optInt("id"), json.optString("text"))
            "scroll" -> AgentAction.Scroll(json.optString("direction", "down"))
            "open_app" -> AgentAction.OpenApp(json.optString("app"))
            "back" -> AgentAction.Back
            "home" -> AgentAction.Home
            else -> AgentAction.Done("Done")
        }
    }.getOrNull()

    fun stop() {
        loopJob?.cancel()
        mainHandler.post {
            runCatching { recognizer?.destroy() }
            recognizer = null
        }
    }
}
