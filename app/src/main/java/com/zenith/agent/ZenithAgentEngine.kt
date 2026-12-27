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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import com.zenith.agent.safety.ZenithSafetyController
import com.zenith.agent.safety.ZenithRecoveryManager
import com.zenith.agent.live.LiveElementTarget
import com.zenith.agent.live.LiveTaskTokenGate
import com.zenith.agent.live.LiveInterruptionCommand
import com.zenith.agent.live.ZenithLiveCommandMapper

class ZenithAgentEngine(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var recognizer: SpeechRecognizer? = null
    private var taskJob: Job? = null
    private var pendingListen: Runnable? = null
    @Volatile private var sessionActive = false
    @Volatile private var pausedForLiveSession = false
    private var pausedForExternalActivity = false
    private var resumeListeningAfterLive = false
    private var recognitionInProgress = false
    private val conversationMemory = ZenithConversationMemory()
    private val installedApps = ZenithInstalledAppRegistry(context)
    private val maxSteps = 12
    private val liveCommandMutex = Mutex()
    private val liveTaskTokenGate = LiveTaskTokenGate()
    private var activeLiveTaskToken: Long? = null
    private var liveTaskCallback: ((String) -> Unit)? = null

    /**
     * Starts one user-initiated voice session. The session remains active
     * between commands, but never starts itself after the user stops it.
     */
    fun listenByVoice() {
        if (pausedForLiveSession) return
        // A fresh activation starts a fresh conversational context.
        conversationMemory.clear()
        pausedForExternalActivity = false
        sessionActive = true
        mainHandler.post {
            if (sessionActive) startListeningInternal()
        }
    }

    private fun ensureRecognizer(): Boolean {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            ZenithOverlayService.updateStatus("Voice unavailable")
            scheduleListen(4000L)
            return false
        }
        if (recognizer != null) return true

        recognizer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        ) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                ZenithOverlayService.updateStatus("Speak now")
            }

            override fun onBeginningOfSpeech() {
                ZenithOverlayService.updateStatus("Hearing speech")
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (!partial.isNullOrBlank()) {
                    ZenithOverlayService.updateStatus("Hearing speech")
                }
            }

            override fun onResults(results: Bundle?) {
                recognitionInProgress = false
                if (pausedForLiveSession) return
                val spoken = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                if (spoken.isNullOrBlank()) {
                    ZenithOverlayService.updateStatus("No words heard")
                    scheduleListen(900L)
                } else {
                    handleRecognizedCommand(spoken)
                }
            }

            override fun onError(error: Int) {
                recognitionInProgress = false
                if (pausedForLiveSession) return
                when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        ZenithOverlayService.updateStatus("Allow mic")
                    }
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                        ZenithOverlayService.updateStatus("Speech offline")
                        scheduleListen(5000L)
                    }
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        ZenithOverlayService.updateStatus("Didn't catch that")
                        scheduleListen(900L)
                    }
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                    SpeechRecognizer.ERROR_CLIENT -> {
                        ZenithOverlayService.updateStatus("Restarting voice")
                        recreateRecognizer()
                        scheduleListen(1200L)
                    }
                    else -> {
                        ZenithOverlayService.updateStatus("Voice error $error")
                        scheduleListen(1500L)
                    }
                }
            }

            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                ZenithOverlayService.updateStatus("Processing speech")
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        return recognizer != null
    }

    private fun startListeningInternal() {
        if (!sessionActive || pausedForLiveSession || recognitionInProgress) return
        // A cancelled coroutine may still be unwinding a blocking operation.
        // Do not start a second command until its finally block has completed.
        if (taskJob?.isCompleted == false) {
            scheduleListen(300L)
            return
        }
        if (!ensureRecognizer()) return

        val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            // ZENITH commands are currently tuned for Indian English recognition.
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // Allow the installed recognition provider to use its available
            // online or offline model. Forcing offline mode can silently prevent
            // recognition on devices without a matching offline language pack.
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
            // Give complete spoken commands a little more time before finalizing them.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        recognitionInProgress = true
        ZenithOverlayService.updateStatus("Starting voice")
        runCatching { recognizer?.startListening(speechIntent) }
            .onFailure {
                recognitionInProgress = false
                recreateRecognizer()
                scheduleListen(1200L)
            }
    }

    private fun scheduleListen(delayMs: Long) {
        if (!sessionActive || pausedForLiveSession) return
        mainHandler.post {
            pendingListen?.let(mainHandler::removeCallbacks)
            val next = Runnable {
                pendingListen = null
                startListeningInternal()
            }
            pendingListen = next
            mainHandler.postDelayed(next, delayMs)
        }
    }

    private fun recreateRecognizer() {
        mainHandler.post {
            runCatching { recognizer?.cancel() }
            runCatching { recognizer?.destroy() }
            recognizer = null
            recognitionInProgress = false
        }
    }

    private fun handleRecognizedCommand(spoken: String) {
        val normalized = spoken.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9 ]"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")

        val stopCommands = setOf(
            "stop", "stop listening", "stop zenith", "zenith stop",
            "quit zenith", "pause listening", "pause zenith"
        )
        if (normalized in stopCommands) {
            stop()
            context.stopService(Intent(context, ZenithOverlayService::class.java))
            return
        }

        if (normalized == "cancel" || normalized == "cancel task") {
            taskJob?.cancel()
            ZenithOverlayService.updateStatus("Paused")
            scheduleListen(700L)
            return
        }

        conversationMemory.addUserCommand(spoken)
        if (tryHandleLocalCommand(spoken)) return
        runGoal(spoken)
    }

    /**
     * Handles clear navigation and exact installed-app launches locally.
     * Ambiguous or complex requests are passed to the AI planner unchanged.
     */
    private fun tryHandleLocalCommand(spoken: String): Boolean {
        val installedLabels = installedApps.getApps().map { it.label }
        val action = ZenithCommandInterpreter.parse(spoken, installedLabels) ?: return false

        // Named recipients are selected in Android's contact picker; no READ_CONTACTS permission.
        if (action is AgentAction.ComposeSmsToContact) {
            pauseListeningForExternalActivity("Choose contact")
            taskJob?.cancel()
            val liveToken = activeLiveTaskToken
            taskJob = scope.launch {
                var resultStatus = "Retry"
                try {
                    val picker = Intent(context, ZenithContactPickerActivity::class.java).apply {
                        putExtra(ZenithContactPickerActivity.EXTRA_MESSAGE, action.message)
                        putExtra(ZenithContactPickerActivity.EXTRA_REQUESTED_NAME, action.contactName)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    withContext(Dispatchers.Main) { context.startActivity(picker) }
                    conversationMemory.addAssistantResult(
                        "Opened contact picker to choose " + action.contactName
                    )
                    resultStatus = "Paused · contact picker opened; choose a contact and review before continuing"
                } catch (_: Exception) {
                    withContext(Dispatchers.Main) {
                        ZenithOverlayService.updateStatus("Retry")
                    }
                } finally {
                    withContext(Dispatchers.Main) { completeLiveTask(resultStatus, liveToken) }
                }
            }
            return true
        }

        // SMS drafting uses Android's system composer and does not require Accessibility.
        // ACTION_SENDTO opens a reviewable draft; ZENITH never transmits the message.
        if (action is AgentAction.ComposeSms) {
            pauseListeningForExternalActivity("Review message")
            taskJob?.cancel()
            val liveToken = activeLiveTaskToken
            taskJob = scope.launch {
                var resultStatus = "Retry"
                try {
                    val intent = Intent(Intent.ACTION_SENDTO).apply {
                        data = android.net.Uri.parse("smsto:" + action.phoneNumber)
                        putExtra("sms_body", action.message)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    val opened = withContext(Dispatchers.Main) {
                        intent.resolveActivity(context.packageManager)?.let {
                            context.startActivity(intent)
                            true
                        } ?: false
                    }
                    if (opened) {
                        resultStatus = "Paused · SMS draft opened; review it and send manually if you choose"
                        conversationMemory.addAssistantResult("SMS draft opened for review")
                    } else {
                        withContext(Dispatchers.Main) {
                            ZenithOverlayService.updateStatus("Retry")
                        }
                    }
                } catch (_: Exception) {
                    withContext(Dispatchers.Main) {
                        ZenithOverlayService.updateStatus("Retry")
                    }
                } finally {
                    withContext(Dispatchers.Main) { completeLiveTask(resultStatus, liveToken) }
                }
            }
            return true
        }

        val service = ZenithAccessibilityService.instance ?: return false
        taskJob?.cancel()
        val liveToken = activeLiveTaskToken
        taskJob = scope.launch {
            var status = "Done"
            try {
                if (action is AgentAction.OpenApp) {
                    val appInfo = installedApps.findByLabel(action.appName)
                    val packageName = appInfo?.packageName
                    if (packageName.isNullOrBlank() ||
                        !ZenithSafetyController.evaluateAppLaunch(packageName).allowed
                    ) {
                        status = "Paused"
                    } else {
                        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
                        if (launchIntent == null) {
                            status = "Retry"
                        } else {
                            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            val launched = withContext(Dispatchers.Main) {
                                runCatching { context.startActivity(launchIntent) }.isSuccess
                            }
                            if (launched) {
                                delay(900L)
                                val activePackage = withContext(Dispatchers.Main) {
                                    service.activePackageName()
                                }
                                status = if (activePackage == packageName) "Done" else "Paused"
                            } else {
                                status = "Retry"
                            }
                        }
                    }
                } else {
                    val protected = withContext(Dispatchers.Main) { service.isProtectedScreen() }
                    if (protected) {
                        status = "Paused"
                    } else {
                        val before = withContext(Dispatchers.Main) { service.readScreenElements() }
                        val beforeSignature = screenFingerprint(before)
                        val beforePackage = withContext(Dispatchers.Main) {
                            service.activePackageName()
                        }
                        val executed = executeAction(service, before, action)
                        if (!executed) {
                            status = "Retry"
                        } else {
                            delay(350L)
                            val after = withContext(Dispatchers.Main) { service.readScreenElements() }
                            val verified = verifyAction(
                                service, action, before, after, beforeSignature, beforePackage
                            )
                            status = if (verified) "Done" else "Paused"
                        }
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                status = "Paused"
                throw cancelled
            } catch (_: Exception) {
                status = "Retry"
            } finally {
                mainHandler.post {
                    val taskStillCurrent = liveToken == null ||
                        (liveToken == activeLiveTaskToken && liveTaskTokenGate.isCurrent(liveToken))
                    completeLiveTask(status, liveToken)
                    if (taskStillCurrent && sessionActive) {
                        conversationMemory.addAssistantResult("Task result: $status")
                        ZenithOverlayService.updateStatus(status)
                        scheduleListen(700L)
                    }
                }
            }
        }
        return true
    }

    fun runGoal(goal: String) {
        if (!sessionActive) return
        taskJob?.cancel()
        val liveToken = activeLiveTaskToken
        taskJob = scope.launch {
            var finalStatus = "Done"
            // Keep the user-initiated session alive after each task outcome.
            var resumeListening = true
            var diagnosticStage = "starting"
            try {
                diagnosticStage = "checking internet"
                if (!isOnline()) {
                    finalStatus = "Offline"
                    resumeListening = true
                    return@launch
                }

                diagnosticStage = "reading AI settings"
                val prefs = context.getSharedPreferences("zenith_prefs", Context.MODE_PRIVATE)
                val endpoint = prefs.getString("api_url", "").orEmpty().trim()
                val apiKey = ZenithSecretStore(context).getApiKey()
                val model = prefs.getString("model", "gpt-4o-mini").orEmpty().trim()
                if (endpoint.isEmpty() || apiKey.isEmpty()) {
                    finalStatus = "Connect AI"
                    return@launch
                }
                val endpointUri = runCatching { java.net.URI(endpoint) }.getOrNull()
                if (endpointUri?.scheme?.equals("https", ignoreCase = true) != true ||
                    endpointUri.host.isNullOrBlank() || endpointUri.rawUserInfo != null
                ) {
                    finalStatus = "Check AI endpoint"
                    return@launch
                }

                diagnosticStage = "checking Accessibility service"
                val service = ZenithAccessibilityService.instance
                if (service == null) {
                    finalStatus = "Enable access"
                    return@launch
                }

                var completed = false
                val recovery = ZenithRecoveryManager(maxObservationRetries = 1)
                val planner = ZenithTaskPlanner()
                for (step in 1..maxSteps) {
                    if (!sessionActive) {
                        finalStatus = "Paused"
                        return@launch
                    }
                    if (withContext(Dispatchers.Main) { service.isProtectedScreen() }) {
                        finalStatus = "Paused"
                        return@launch
                    }

                    diagnosticStage = "reading the phone screen"
                    ZenithOverlayService.updateStatus("Thinking")
                    val elements = withContext(Dispatchers.Main) { service.readScreenElements() }
                    val contextSummary = withContext(Dispatchers.Main) {
                        service.screenContextSummary(elements) + "\n" +
                            ZenithScreenContextBuilder.buildOverview(elements)
                    }
                    // Use a screenshot only when the accessibility tree is too sparse.
                    diagnosticStage = "capturing screen context"
                    val informativeNodes = elements.count { it.label.length >= 2 }
                    val screenshotB64 = if (elements.size < 5 || informativeNodes < 3) captureBase64(service) else null
                    diagnosticStage = "sending request to AI"
                    val action = callModelEndpoint(
                        endpoint, apiKey, model, goal, conversationMemory.previousContext(),
                        planner.planningContext(goal, maxSteps - step + 1),
                        contextSummary, elements, screenshotB64
                    )

                    if (action == null) {
                        finalStatus = "Retry"
                        resumeListening = true
                        return@launch
                    }
                    if (action is AgentAction.Done) {
                        completed = true
                        break
                    }

                    val actionKey = action.toString()
                    if (recovery.wasActionPreviouslyFailed(actionKey)) {
                        finalStatus = "Paused"
                        conversationMemory.addAssistantResult(
                            "A previously failed action was proposed again. It was blocked to avoid repeating it."
                        )
                        resumeListening = true
                        return@launch
                    }

                    diagnosticStage = "executing AI action"
                    val beforeSignature = screenFingerprint(elements)
                    val beforePackage = withContext(Dispatchers.Main) {
                        service.activePackageName()
                    }
                    if (!executeAction(service, elements, action)) {
                        recovery.recordFailedAction(actionKey)
                        recovery.onActionFailed()
                        // A false result can still follow a partial side effect.
                        // Re-observe for diagnostics, but do not issue another plan.
                        withContext(Dispatchers.Main) { service.readScreenElements() }
                        finalStatus = "Paused"
                        resumeListening = true
                        return@launch
                    }

                    // Observe until the screen settles or the bounded wait expires.
                    // This handles slower app transitions without replaying the action.
                    var afterElements = observeSettledScreen(service)
                    var verified = verifyAction(
                        service, action, elements, afterElements, beforeSignature, beforePackage
                    )
                    if (!verified && recovery.canRetryObservation()) {
                        // Re-observe once; never replay the original action automatically.
                        delay(400L)
                        afterElements = withContext(Dispatchers.Main) {
                            service.readScreenElements()
                        }
                        verified = verifyAction(
                            service, action, elements, afterElements, beforeSignature, beforePackage
                        )
                    }
                    if (!verified) {
                        recovery.recordFailedAction(actionKey)
                        val canReplan = recovery.onActionFailed() &&
                            recovery.canReplanAfterUnverified(action)
                        if (canReplan) {
                            conversationMemory.addAssistantResult(
                                "The previous action was not verified. Use the newly observed screen " +
                                    "to choose a different safe next action; never replay it automatically."
                            )
                            continue
                        }
                        finalStatus = "Paused"
                        // Repeated failures pause; the same action is never replayed automatically.
                        resumeListening = true
                        return@launch
                    }
                    recovery.onActionVerified()
                    planner.recordVerifiedAction(action)
                }

                if (completed) {
                    finalStatus = "Done"
                    resumeListening = true
                } else if (finalStatus == "Done") {
                    // Reaching the step limit is not proof that the requested task finished.
                    finalStatus = "Retry"
                    resumeListening = true
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                finalStatus = "Paused"
                throw cancelled
            } catch (error: Exception) {
                finalStatus = if (error is SecurityException) {
                    "Android blocked: $diagnosticStage"
                } else when {
                    error.message?.startsWith("AI key rejected") == true -> "AI key rejected"
                    error.message?.startsWith("AI credits required") == true -> "AI credits required"
                    error.message?.startsWith("AI access denied") == true -> "AI access denied"
                    error.message?.startsWith("AI model or endpoint not found") == true -> "Check model/URL"
                    error.message?.startsWith("AI rate limit") == true -> "AI rate limited"
                    error.message?.startsWith("AI server error") == true -> "AI server error"
                    error.message?.startsWith("AI request failed (") == true ->
                        error.message!!.substringBefore(":").take(40)
                    error is org.json.JSONException -> "AI response invalid"
                    error is java.net.SocketTimeoutException -> "AI timeout"
                    error is java.net.UnknownHostException -> "AI network error"
                    else -> "AI error: ${error.javaClass.simpleName}".take(40)
                }
                resumeListening = true
            } finally {
                mainHandler.post {
                    val taskStillCurrent = liveToken == null ||
                        (liveToken == activeLiveTaskToken && liveTaskTokenGate.isCurrent(liveToken))
                    completeLiveTask(finalStatus, liveToken)
                    if (taskStillCurrent && sessionActive) {
                        conversationMemory.addAssistantResult("Task result: $finalStatus")
                        ZenithOverlayService.updateStatus(finalStatus)
                        if (resumeListening) scheduleListen(1100L)
                    }
                }
            }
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
        val latch = CountDownLatch(1)
        var encoded: String? = null
        service.captureVisualFallback { bitmap ->
            try {
                if (bitmap != null) {
                    val out = ByteArrayOutputStream()
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 60, out)
                    encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    bitmap.recycle()
                }
            } finally {
                latch.countDown()
            }
        }
        latch.await(1000L, TimeUnit.MILLISECONDS)
        return encoded
    }
    /**
     * Waits for a changing screen to settle, using fresh accessibility snapshots.
     * The bounded polling never repeats or triggers the original action.
     */
    private suspend fun observeSettledScreen(
        service: ZenithAccessibilityService,
        maxAttempts: Int = 6
    ): List<UiNodeItem> {
        var latest = emptyList<UiNodeItem>()
        var previousSignature: String? = null
        var stableObservations = 0

        repeat(maxAttempts) {
            delay(250L)
            latest = withContext(Dispatchers.Main) { service.readScreenElements() }
            val signature = screenFingerprint(latest)
            if (signature == previousSignature && latest.isNotEmpty()) {
                stableObservations += 1
                if (stableObservations >= 1) return latest
            } else {
                stableObservations = 0
            }
            previousSignature = signature
        }
        return latest
    }

    private fun screenFingerprint(elements: List<UiNodeItem>): String =
        elements.joinToString("|") {
            "${it.packageName}:${it.label}:${it.bounds.flattenToString()}:" +
                "${it.clickable}:${it.editable}:${it.selected}:${it.focused}:${it.checkable}:${it.checked}"
        }

    private suspend fun waitForForegroundPackage(
        service: ZenithAccessibilityService,
        expectedPackage: String,
        attempts: Int = 25
    ): Boolean {
        for (attempt in 0 until attempts.coerceIn(1, 40)) {
            val activePackage = withContext(Dispatchers.Main) {
                service.activePackageName()
            }
            if (activePackage == expectedPackage) return true
            delay(100L)
        }
        return false
    }

    private suspend fun executeAction(
        service: ZenithAccessibilityService,
        elements: List<UiNodeItem>,
        action: AgentAction
    ): Boolean {
        val activePackage = withContext(Dispatchers.Main) {
            service.activePackageName()
        }
        if (activePackage.isBlank() ||
            withContext(Dispatchers.Main) { service.isProtectedScreen() } ||
            ZenithSafetyController.isProtectedPackage(activePackage)
        ) {
            ZenithOverlayService.updateStatus("Paused")
            return false
        }
        return when (action) {
            is AgentAction.Tap -> {
                val target = elements.firstOrNull { it.id == action.id } ?: return false
                val tapSafety = ZenithSafetyController.evaluateTap(
                    target, withContext(Dispatchers.Main) { service.activePackageName() }
                )
                if (!tapSafety.allowed) {
                    ZenithOverlayService.updateStatus("Paused")
                    return false
                }
                val current = withContext(Dispatchers.Main) {
                    ZenithUiTargetMatcher.findTapTarget(
                        target, service.readScreenElements()
                    )
                } ?: return false
                ZenithOverlayService.highlightBounds(current.bounds)
                withContext(Dispatchers.Main) { service.tapBoundsAwait(current.bounds) }
            }
            is AgentAction.Type -> {
                val target = elements.firstOrNull { it.id == action.id } ?: return false
                val typeSafety = ZenithSafetyController.evaluateType(
                    target, action.text,
                    withContext(Dispatchers.Main) { service.activePackageName() }
                )
                if (!typeSafety.allowed) {
                    ZenithOverlayService.updateStatus("Paused")
                    return false
                }
                val current = withContext(Dispatchers.Main) {
                    ZenithUiTargetMatcher.findEditableTarget(
                        target, service.readScreenElements()
                    )
                } ?: return false
                ZenithOverlayService.highlightBounds(current.bounds)
                withContext(Dispatchers.Main) {
                    service.typeIntoBounds(current.bounds, action.text)
                }
            }
            is AgentAction.Scroll -> {
                if (action.direction !in setOf("up", "down")) return false
                val hasScrollable = withContext(Dispatchers.Main) {
                    service.readScreenElements().any { it.scrollable }
                }
                if (!hasScrollable) return false
                withContext(Dispatchers.Main) { service.scrollScreenAwait(action.direction) }
            }
            is AgentAction.OpenApp -> {
                if (action.appName.isBlank() || action.appName.length > 80) return false
                val match = installedApps.findByLabel(action.appName) ?: return false
                if (!ZenithSafetyController.evaluateAppLaunch(match.packageName).allowed) {
                    ZenithOverlayService.updateStatus("Paused")
                    return false
                }
                val launch = context.packageManager.getLaunchIntentForPackage(match.packageName) ?: return false
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(launch) }.isSuccess
            }
            is AgentAction.OpenUrl -> {
                val uri = runCatching { android.net.Uri.parse(action.url) }.getOrNull()
                    ?: return false
                if (uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank() ||
                    uri.userInfo != null || action.url.length > 2048
                ) return false
                val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                withContext(Dispatchers.Main) {
                    intent.resolveActivity(context.packageManager) != null &&
                        runCatching { context.startActivity(intent) }.isSuccess
                }
            }
            is AgentAction.OpenSettings -> {
                val settingsAction = when (action.section) {
                    "general" -> android.provider.Settings.ACTION_SETTINGS
                    "wifi" -> android.provider.Settings.ACTION_WIFI_SETTINGS
                    "bluetooth" -> android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
                    "display" -> android.provider.Settings.ACTION_DISPLAY_SETTINGS
                    "sound" -> android.provider.Settings.ACTION_SOUND_SETTINGS
                    "location" -> android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS
                    "apps" -> android.provider.Settings.ACTION_APPLICATION_SETTINGS
                    "security" -> android.provider.Settings.ACTION_SECURITY_SETTINGS
                    else -> return false
                }
                val settingsIntent = Intent(settingsAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                withContext(Dispatchers.Main) {
                    runCatching { context.startActivity(settingsIntent) }.isSuccess
                }
            }
            AgentAction.TakeScreenshot -> withContext(Dispatchers.Main) {
                service.performGlobalAction(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT
                )
            }
            is AgentAction.SpeakDeviceInfo -> {
                val spoken = when (action.kind) {
                    "time" -> "The time is " + java.text.DateFormat.getTimeInstance(
                        java.text.DateFormat.SHORT, Locale.getDefault()
                    ).format(java.util.Date())
                    "date" -> "Today is " + java.text.DateFormat.getDateInstance(
                        java.text.DateFormat.FULL, Locale.getDefault()
                    ).format(java.util.Date())
                    "battery" -> {
                        val battery = context.registerReceiver(
                            null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                        )
                        val level = battery?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
                        val scale = battery?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1) ?: -1
                        if (level >= 0 && scale > 0) {
                            "Battery level is ${(level * 100) / scale} percent."
                        } else {
                            "I couldn't read the battery level right now."
                        }
                    }
                    else -> return false
                }
                ZenithOverlayService.updateStatus("Speaking")
                ZenithSpeechOutput(context).speak(spoken)
            }
            AgentAction.ReadScreen -> {
                val spokenText = elements.asSequence()
                    .filter { !it.password && !service.isSensitiveLabel(it.label) }
                    .map { it.label.trim() }
                    .filter {
                        it.isNotBlank() &&
                            !it.startsWith("Unlabelled", ignoreCase = true) &&
                            !it.startsWith("Password field", ignoreCase = true)
                    }
                    .distinct()
                    .joinToString(". ")
                    .take(1400)
                if (spokenText.isBlank()) {
                    false
                } else {
                    ZenithOverlayService.updateStatus("Reading")
                    ZenithSpeechOutput(context).speak(spokenText)
                }
            }
            is AgentAction.MediaControl -> withContext(Dispatchers.Main) {
                val audioManager = context.getSystemService(android.content.Context.AUDIO_SERVICE)
                    as? android.media.AudioManager ?: return@withContext false
                val keyCode = when (action.command) {
                    "pause" -> android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
                    "play" -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY
                    "next" -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
                    "previous" -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    "toggle" -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                    else -> return@withContext false
                }
                val downTime = android.os.SystemClock.uptimeMillis()
                val down = android.view.KeyEvent(
                    downTime, downTime, android.view.KeyEvent.ACTION_DOWN, keyCode, 0
                )
                val upTime = android.os.SystemClock.uptimeMillis()
                val up = android.view.KeyEvent(
                    downTime, upTime, android.view.KeyEvent.ACTION_UP, keyCode, 0
                )
                audioManager.dispatchMediaKeyEvent(down)
                audioManager.dispatchMediaKeyEvent(up)
                true
            }
            is AgentAction.AdjustVolume -> withContext(Dispatchers.Main) {
                val audioManager = context.getSystemService(android.content.Context.AUDIO_SERVICE)
                    as? android.media.AudioManager ?: return@withContext false
                when (action.command) {
                    "up" -> audioManager.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_RAISE, 0)
                    "down" -> audioManager.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_LOWER, 0)
                    "mute" -> audioManager.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_MUTE, 0)
                    "unmute" -> audioManager.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_UNMUTE, 0)
                    else -> return@withContext false
                }
                true
            }
            is AgentAction.OpenSystemPanel -> withContext(Dispatchers.Main) {
                when (action.panel) {
                    "notifications" -> service.performGlobalAction(
                        android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                    )
                    "quick_settings" -> service.performGlobalAction(
                        android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
                    )
                    "recents" -> service.performGlobalAction(
                        android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS
                    )
                    else -> false
                }
            }
            is AgentAction.SearchInApp -> {
                if (action.appName.isBlank() || action.appName.length > 80 ||
                    action.query.isBlank() || action.query.length > 300
                ) return false
                val match = installedApps.findByLabel(action.appName) ?: return false
                if (!ZenithSafetyController.evaluateAppLaunch(match.packageName).allowed) {
                    ZenithOverlayService.updateStatus("Paused")
                    return false
                }
                val launch = context.packageManager.getLaunchIntentForPackage(match.packageName) ?: return false
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val launched = withContext(Dispatchers.Main) {
                    runCatching { context.startActivity(launch) }.isSuccess
                }
                if (!launched) return false
                if (!waitForForegroundPackage(service, match.packageName)) return false
                val protected = withContext(Dispatchers.Main) { service.isProtectedScreen() }
                if (protected) {
                    ZenithOverlayService.updateStatus("Paused")
                    return false
                }
                val beforeSearch = withContext(Dispatchers.Main) {
                    service.readScreenElements()
                }
                val submitted = withContext(Dispatchers.Main) {
                    service.searchInCurrentApp(action.query)
                }
                if (!submitted) return false
                var afterSearch = emptyList<UiNodeItem>()
                var queryVisible = false
                var resultsChanged = false
                // Return as soon as the query or result screen appears; allow slower apps
                // a bounded window rather than relying on one fixed sleep.
                for (attempt in 0 until 20) {
                    delay(150L)
                    afterSearch = withContext(Dispatchers.Main) {
                        service.readScreenElements()
                    }
                    queryVisible = afterSearch.any {
                        !it.password && it.label.contains(action.query.take(80), ignoreCase = true)
                    }
                    resultsChanged = screenFingerprint(afterSearch) != screenFingerprint(beforeSearch)
                    if (queryVisible || resultsChanged) break
                }
                queryVisible || resultsChanged
            }
            AgentAction.Back -> withContext(Dispatchers.Main) {
                service.performGlobalAction(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
                )
            }
            AgentAction.Home -> withContext(Dispatchers.Main) {
                service.performGlobalAction(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
                )
            }
            AgentAction.Submit -> withContext(Dispatchers.Main) {
                service.submitFocusedTextField()
            }
            is AgentAction.TypeFocused -> {
                if (action.text.isBlank() || action.text.length > 500) return false
                val editable = elements.filter { it.editable && it.enabled && !it.password }
                val target = editable.firstOrNull { it.focused } ?: editable.singleOrNull()
                    ?: return false
                val safety = ZenithSafetyController.evaluateType(target, action.text, activePackage)
                if (!safety.allowed) {
                    ZenithOverlayService.updateStatus("Paused")
                    false
                } else {
                    withContext(Dispatchers.Main) { service.typeIntoFocusedField(action.text) }
                }
            }
            is AgentAction.ComposeSms,
            is AgentAction.ComposeSmsToContact -> false
            is AgentAction.Search -> {
                if (action.query.isBlank() || action.query.length > 300) return false
                val searchedInApp = withContext(Dispatchers.Main) {
                    service.searchInCurrentApp(action.query)
                }
                if (searchedInApp) {
                    true
                } else {
                    val webSearch = Intent(Intent.ACTION_WEB_SEARCH).apply {
                        putExtra(android.app.SearchManager.QUERY, action.query)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    val canHandle = webSearch.resolveActivity(context.packageManager) != null
                    if (canHandle) {
                        runCatching { context.startActivity(webSearch) }.isSuccess
                    } else {
                        val url = android.net.Uri.parse(
                            "https://www.google.com/search?q=" + android.net.Uri.encode(action.query)
                        )
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }.isSuccess
                    }
                }
            }
            is AgentAction.Done -> true
        }
    }


    /**
     * Executes one allowlisted live-session command through the same ZENITH
     * safety, fresh-target matching and verification path used by the planner.
     * No transport command is allowed to call AccessibilityService directly.
     */
    suspend fun executeLiveCommand(
        service: ZenithAccessibilityService,
        method: String,
        params: JSONObject,
        frameWidth: Int,
        frameHeight: Int
    ): Boolean = liveCommandMutex.withLock {
        val beforePackage = withContext(Dispatchers.Main) {
            service.activePackageName()
        }
        if (beforePackage.isBlank() ||
            ZenithSafetyController.isProtectedPackage(beforePackage) ||
            withContext(Dispatchers.Main) { service.isProtectedScreen() }
        ) return@withLock false

        val before = withContext(Dispatchers.Main) {
            service.readScreenElements()
        }
        // Do not let a window transition between observation and mapping
        // redirect a coordinate command into a different application.
        if (withContext(Dispatchers.Main) { service.activePackageName() } != beforePackage ||
            withContext(Dispatchers.Main) { service.isProtectedScreen() }
        ) return@withLock false

        val metrics = context.resources.displayMetrics
        val liveTargets = before.map { item ->
            LiveElementTarget(
                id = item.id,
                clickable = item.clickable,
                enabled = item.enabled,
                password = item.password,
                left = item.bounds.left,
                top = item.bounds.top,
                right = item.bounds.right,
                bottom = item.bounds.bottom
            )
        }
        val payload = LinkedHashMap<String, Any?>()
        val payloadKeys = params.keys()
        while (payloadKeys.hasNext()) {
            val key = payloadKeys.next()
            val value = params.opt(key)
            if (value !== JSONObject.NULL) payload[key] = value
        }
        val action = ZenithLiveCommandMapper.map(
            method, payload, liveTargets, frameWidth, frameHeight,
            metrics.widthPixels, metrics.heightPixels
        ) ?: return@withLock false

        val beforeSignature = screenFingerprint(before)
        if (withContext(Dispatchers.Main) { service.activePackageName() } != beforePackage) {
            return@withLock false
        }
        if (!executeAction(service, before, action)) return@withLock false

        // A remote command is never replayed. Observe once after execution and
        // stop if the action crossed into a protected screen.
        delay(350L)
        val after = observeSettledScreen(service)
        if (withContext(Dispatchers.Main) { service.isProtectedScreen() }) {
            ZenithOverlayService.updateStatus("Paused")
            return@withLock false
        }
        if (withContext(Dispatchers.Main) { service.activePackageName() } != beforePackage) {
            return@withLock false
        }
        verifyAction(service, action, before, after, beforeSignature, beforePackage)
    }

    private suspend fun verifyAction(
        service: ZenithAccessibilityService,
        action: AgentAction,
        before: List<UiNodeItem>,
        after: List<UiNodeItem>,
        beforeSignature: String,
        beforePackage: String
    ): Boolean {
        return when (action) {
            is AgentAction.Type -> after.any {
                !it.password && it.label.contains(action.text.take(80), ignoreCase = true)
            }
            is AgentAction.TypeFocused ->
                ZenithTypingVerifier.wasTypedIntoUiNodes(after, action.text)
            is AgentAction.Search -> {
                val queryVisible = after.any { !it.password && it.label.contains(action.query.take(80), true) }
                val newResultsVisible = after.any { item ->
                    before.none { old -> old.label == item.label && old.bounds == item.bounds }
                }
                val screenChanged = screenFingerprint(after) != beforeSignature
                screenChanged && (queryVisible || newResultsVisible)
            }
            is AgentAction.SearchInApp -> {
                val appInfo = installedApps.findByLabel(action.appName)
                val activePackage = withContext(Dispatchers.Main) {
                    service.activePackageName()
                }
                appInfo != null && activePackage == appInfo.packageName
            }
            is AgentAction.OpenApp -> {
                val expectedApp = installedApps.findByLabel(action.appName)
                val currentPackage = withContext(Dispatchers.Main) {
                    service.activePackageName()
                }
                ZenithAppLaunchVerifier.isExpectedPackage(
                    expectedApp?.packageName,
                    currentPackage
                )
            }
            is AgentAction.Tap,
            is AgentAction.Scroll,
            is AgentAction.OpenSettings,
            is AgentAction.OpenUrl,
            is AgentAction.OpenSystemPanel,
            is AgentAction.AdjustVolume,
            is AgentAction.MediaControl,
            is AgentAction.SpeakDeviceInfo,
            AgentAction.ReadScreen,
            AgentAction.TakeScreenshot -> true
            is AgentAction.ComposeSms,
            is AgentAction.ComposeSmsToContact,
            AgentAction.Back,
            AgentAction.Home,
            AgentAction.Submit -> screenFingerprint(after) != beforeSignature
            is AgentAction.Done -> true
        }
    }
    private fun callModelEndpoint(
        endpoint: String,
        apiKey: String,
        model: String,
        goal: String,
        previousConversation: String,
        planningContext: String,
        contextSummary: String,
        elements: List<UiNodeItem>,
        screenshotB64: String?
    ): AgentAction? {
        val listText = ZenithScreenContextBuilder.buildElementList(elements)
        val prompt = buildString {
            if (previousConversation.isNotBlank()) {
                append("Recent conversation context (use only to resolve references such as it, that, or there; ")
                append("the newest user goal always takes priority):\n")
                append(previousConversation)
                append("\n")
            }
            append("Newest user goal: $goal\n")
            append("Task planning progress:\n$planningContext\n")
            append("Current screen context:\n$contextSummary\n")
            append("Visible screen elements (IDs are valid only for this snapshot):\n$listText\n")
            append(
                "Interpret the user goal literally and preserve the requested app or target. " +
                    "For a multi-part request, keep the full goal and complete its parts in the spoken order; " +
                    "perform only the next required step, then re-observe and verify before continuing. " +
                    "Do not skip a requested step, restart a completed step, or report done while any part remains. " +
                    "Choose one small next action based only on this screen. " +
                    "Never invent an element ID. Tap only clickable=true items; type only into editable=true items. " +
                    "When labels repeat, use each element's position hint, viewId, class, and nearby visible context " +
                    "to distinguish the exact intended control; if the target remains ambiguous, do not guess or tap. " +
                    "For search/find/look-up goals: identify search inputs using their label, hint, viewId, and class; " +
                    "prefer an editable field whose metadata contains search or query. Type the exact query directly " +
                    "into an editable search field (the device will focus it); tap a separate search control only if needed. " +
                    "Then use submit to press the focused field's keyboard action, or tap a visible Search button. " +
                    "Do not say done until search results or the requested destination are visibly present. " +
                    "Never type into password fields. Do not perform payments, purchases, sending, deletion, " +
                    "or other irreversible actions. If the goal is complete, return done. " +
                    "For requests to open Android system settings, use open_settings with a supported section " +
                    "(wifi, bluetooth, display, sound, location, apps, security, or general). " +
                    "Opening a settings page is allowed; changing a setting requires the user's direct action. " +
                    "For notification shade, quick settings, or Recent Apps requests, use open_panel with notifications, quick_settings, or recents. " +
                    "For an explicit request to capture the current screen, use take_screenshot. " +
                    "For an explicit request to read the current screen aloud, use read_screen. " +
                    "For an explicit HTTP or HTTPS website address, use open_url with the complete URL. " +
                    "Return JSON only: " +
                    "{\"action\":\"tap|type|scroll|open_app|open_url|open_settings|open_panel|take_screenshot|read_screen|back|home|submit|done\"," +
                    "\"id\":1,\"text\":\"\",\"direction\":\"down\",\"app\":\"\",\"section\":\"wifi\",\"panel\":\"notifications|quick_settings|recents\",\"summary\":\"Done\"}"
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
            put("temperature", 0.1)
            put("max_tokens", 160)
            put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", userContent)))
        }
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        return try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val responseCode = conn.responseCode
            val responseStream = if (responseCode in 200..299) conn.inputStream else conn.errorStream
            val raw = responseStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (responseCode !in 200..299) {
                val message = runCatching {
                    JSONObject(raw).optJSONObject("error")?.optString("message").orEmpty()
                }.getOrDefault("")
                val diagnostic = when (responseCode) {
                    401 -> "AI key rejected (401)"
                    402 -> "AI credits required (402)"
                    403 -> "AI access denied (403)"
                    404 -> "AI model or endpoint not found (404)"
                    429 -> "AI rate limit (429)"
                    in 500..599 -> "AI server error ($responseCode)"
                    else -> "AI request failed ($responseCode)"
                }
                throw IllegalStateException(diagnostic + if (message.isNotBlank()) ": " + message.take(120) else "")
            }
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
                "tap" -> AgentAction.Tap(json.optInt("id", -1))
                "type" -> AgentAction.Type(json.optInt("id", -1), json.optString("text"))
                "scroll" -> AgentAction.Scroll(json.optString("direction", "down"))
                "open_app" -> AgentAction.OpenApp(json.optString("app"))
                "open_url" -> AgentAction.OpenUrl(json.optString("url"))
                "open_settings" -> AgentAction.OpenSettings(json.optString("section"))
                "open_panel" -> AgentAction.OpenSystemPanel(json.optString("panel"))
                "take_screenshot" -> AgentAction.TakeScreenshot
                "read_screen" -> AgentAction.ReadScreen
                "back" -> AgentAction.Back
                "home" -> AgentAction.Home
                "submit" -> AgentAction.Submit
                "done" -> AgentAction.Done(json.optString("summary", "Done"))
                else -> null
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * External system screens (contact picker and SMS composer) must not be
     * listened to as command input. The user explicitly reactivates ZENITH
     * after reviewing or cancelling the external screen.
     */
    private fun pauseListeningForExternalActivity(status: String) {
        sessionActive = false
        pausedForExternalActivity = true
        mainHandler.post {
            pendingListen?.let(mainHandler::removeCallbacks)
            pendingListen = null
            recognitionInProgress = false
            runCatching { recognizer?.cancel() }
            runCatching { recognizer?.destroy() }
            recognizer = null
            ZenithOverlayService.updateStatus(status)
        }
    }

    /**
     * Runs a transcript-backed client delegation through ZENITH's existing
     * local parser/planner. GPT-Live transcript text is treated as untrusted
     * user input; all existing safety checks and post-action verification remain.
     */
    fun handleLiveDelegatedCommand(
        spoken: String,
        recentAssistantContext: String,
        onComplete: (String) -> Unit
    ): Boolean {
        if (!pausedForLiveSession || spoken.isBlank() || spoken.length > 1200) return false
        mainHandler.post {
            if (!pausedForLiveSession) {
                onComplete("ZENITH is no longer in live mode. No action was started.")
                return@post
            }
            if (LiveInterruptionCommand.isCancelInstruction(spoken)) {
                val cancelled = cancelLiveDelegatedTask()
                onComplete(
                    if (cancelled) "Your voice command cancelled the active phone task. No further steps will run."
                    else "There was no active phone task to cancel. Use the ZENITH Stop control to end the live session."
                )
                return@post
            }
            if (taskJob?.isCompleted == false) {
                onComplete("ZENITH is busy with another instruction. No action was started.")
                return@post
            }
            if (recentAssistantContext.isNotBlank()) {
                conversationMemory.addAssistantResult(
                    "Recent GPT-Live context: " + recentAssistantContext.take(150)
                )
            }
            sessionActive = true
            val token = liveTaskTokenGate.begin()
            activeLiveTaskToken = token
            liveTaskCallback = onComplete
            handleRecognizedCommand(spoken)
        }
        return true
    }

    private fun completeLiveTask(status: String, token: Long?) {
        if (token == null || token != activeLiveTaskToken || !liveTaskTokenGate.isCurrent(token)) return
        val callback = liveTaskCallback ?: return
        activeLiveTaskToken = null
        liveTaskCallback = null
        liveTaskTokenGate.invalidate()
        callback("ZENITH task status: $status. Only this verified status may be reported as completed.")
    }

    /**
     * Cancels only the active delegated phone task. The live voice session stays
     * connected so the user can issue another instruction after cancellation
     * has fully unwound.
     */
    fun cancelLiveDelegatedTask(): Boolean {
        if (!pausedForLiveSession) return false
        val token = activeLiveTaskToken ?: return false
        if (!liveTaskTokenGate.isCurrent(token)) return false

        val callback = liveTaskCallback
        liveTaskTokenGate.invalidate()
        activeLiveTaskToken = null
        liveTaskCallback = null
        taskJob?.cancel()
        ZenithOverlayService.updateStatus("Paused · task cancelled")
        callback?.invoke(
            "ZENITH task status: Cancelled by your voice command. No further steps will be executed."
        )
        return true
    }

    /**
     * Ends the delegated task boundary when the realtime session stops or fails.
     * Cancelling the coroutine prevents later steps; invalidating its token makes
     * any already-posted finally callback unable to report a stale result.
     */
    fun endLiveSession() {
        if (!pausedForLiveSession) return
        liveTaskTokenGate.invalidate()
        activeLiveTaskToken = null
        liveTaskCallback = null
        taskJob?.cancel()
        // Keep the Job reference until cancellation has fully unwound; the
        // listener and next delegated task both wait for isCompleted.
    }

    fun pauseForLiveSession(): Boolean {
        if (taskJob?.isCompleted == false) return false
        if (pausedForLiveSession) return true
        resumeListeningAfterLive = sessionActive
        pausedForLiveSession = true
        val pauseRecognizer = Runnable {
            pendingListen?.let(mainHandler::removeCallbacks)
            pendingListen = null
            recognitionInProgress = false
            runCatching { recognizer?.cancel() }
            runCatching { recognizer?.destroy() }
            recognizer = null
            ZenithOverlayService.updateStatus("Live AI microphone active")
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            pauseRecognizer.run()
        } else {
            mainHandler.post(pauseRecognizer)
        }
        return true
    }

    fun resumeVoiceAfterLiveSession() {
        if (!pausedForLiveSession) return
        pausedForLiveSession = false
        // A delegated command temporarily activates the planner even when local
        // listening was off. Restore the exact pre-live listening state.
        val shouldResume = resumeListeningAfterLive && !pausedForExternalActivity
        resumeListeningAfterLive = false
        pausedForExternalActivity = false
        sessionActive = shouldResume
        if (shouldResume) scheduleListen(500L)
    }

    fun stop() {
        completeLiveTask("Paused · task interrupted", activeLiveTaskToken)
        liveTaskTokenGate.invalidate()
        activeLiveTaskToken = null
        liveTaskCallback = null
        pausedForExternalActivity = false
        sessionActive = false
        pausedForLiveSession = false
        resumeListeningAfterLive = false
        taskJob?.cancel()
        taskJob = null
        mainHandler.post {
            pendingListen?.let(mainHandler::removeCallbacks)
            pendingListen = null
            recognitionInProgress = false
            runCatching { recognizer?.cancel() }
            runCatching { recognizer?.destroy() }
            recognizer = null
        }
    }
}
