package com.zenith.agent

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.hardware.display.DisplayManager
import android.view.Display
import android.util.DisplayMetrics
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.UUID
import com.zenith.agent.live.LiveTranscriptBuffer
import com.zenith.agent.live.ZenithCaptureGeometry
import com.zenith.agent.live.LiveInterruptionCommand

private class ZenithSdpOperation : SdpObserver {
    private val result = CompletableDeferred<SessionDescription?>()
    override fun onCreateSuccess(value: SessionDescription) { result.complete(value) }
    override fun onSetSuccess() { result.complete(null) }
    override fun onCreateFailure(message: String) { result.completeExceptionally(IllegalStateException("SDP creation failed")) }
    override fun onSetFailure(message: String) { result.completeExceptionally(IllegalStateException("SDP application failed")) }
    suspend fun await() = withTimeout(15_000L) { result.await() }
}

private open class ZenithPeerEvents : PeerConnection.Observer {
    val iceGathered = CompletableDeferred<Unit>()
    override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
    override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
    override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
    override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
        if (state == PeerConnection.IceGatheringState.COMPLETE) iceGathered.complete(Unit)
    }
    override fun onIceCandidate(candidate: org.webrtc.IceCandidate) = Unit
    override fun onIceCandidatesRemoved(candidates: Array<org.webrtc.IceCandidate>) = Unit
    override fun onAddStream(stream: MediaStream) = Unit
    override fun onRemoveStream(stream: MediaStream) = Unit
    override fun onDataChannel(channel: DataChannel) = Unit
    override fun onRenegotiationNeeded() = Unit
    override fun onAddTrack(receiver: RtpReceiver, mediaStreams: Array<MediaStream>) = Unit
    override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) = Unit
}

class ZenithRealtimePeer(
    private val context: Context,
    private val projectionPermission: Intent,
    private val onStatus: (String) -> Unit,
    private val onStopping: () -> Unit,
    private val onEnded: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var displayManager: DisplayManager? = null
    @Volatile private var captureGeometry: ZenithCaptureGeometry? = null
    private val rotationRunnable = Runnable { refreshCaptureGeometry() }
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY || closing.get()) return
            mainHandler.removeCallbacks(rotationRunnable)
            mainHandler.postDelayed(rotationRunnable, 300L)
        }
    }
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Zenith-GPT-Live") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(worker + SupervisorJob())
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closing = AtomicBoolean(false)
    private val endedNotified = AtomicBoolean(false)

    private var egl: EglBase? = null
    private var audioDevice: JavaAudioDeviceModule? = null
    private var factory: PeerConnectionFactory? = null
    private var peer: PeerConnection? = null
    private var audioSource: org.webrtc.AudioSource? = null
    private var audioTrack: org.webrtc.AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var textureHelper: SurfaceTextureHelper? = null
    private var screenCapturer: ScreenCapturerAndroid? = null
    private var eventChannel: DataChannel? = null
    private val sessionStarted = CompletableDeferred<Unit>()
    private val sessionClosed = CompletableDeferred<Unit>()
    private val transcriptBuffer = LiveTranscriptBuffer()
    private val outputTranscriptBuffer = LiveTranscriptBuffer(maxFragments = 80, maxChars = 3_000)
    private val delegationLock = Any()
    private val handledDelegationIds = LinkedHashSet<String>()
    private val delegatedCommandInProgress = AtomicBoolean(false)
    private var interruptionWatchJob: Job? = null

    private val peerEvents = object : ZenithPeerEvents() {
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
            if (state == PeerConnection.IceConnectionState.FAILED ||
                state == PeerConnection.IceConnectionState.CLOSED
            ) fail("Live connection lost")
        }

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
            if (newState == PeerConnection.PeerConnectionState.FAILED ||
                newState == PeerConnection.PeerConnectionState.CLOSED
            ) fail("Live connection lost")
        }
    }

    private val dataObserver = object : DataChannel.Observer {
        override fun onBufferedAmountChange(previousAmount: Long) = Unit
        override fun onStateChange() {
            if (eventChannel?.state() == DataChannel.State.CLOSED) fail("Live event channel closed")
        }
        override fun onMessage(buffer: DataChannel.Buffer) {
            if (buffer.binary || buffer.data.remaining() > 64 * 1024) {
                fail("Invalid live event")
                return
            }
            val raw = Charsets.UTF_8.decode(buffer.data).toString()
            val event = runCatching { JSONObject(raw) }.getOrNull() ?: run {
                fail("Invalid live event")
                return
            }
            when (event.optString("type")) {
                "session.started" -> {
                    if (!sessionStarted.isCompleted) sessionStarted.complete(Unit)
                    status("Live AI connected")
                }
                "session.output_transcript.delta" -> {
                    outputTranscriptBuffer.append(
                        event.optString("event_id"),
                        event.optString("delta"),
                        event.optLong("start_ms", -1L),
                        event.optLong("end_ms", -1L)
                    )
                    status("Live AI speaking")
                }
                "session.input_transcript.delta" -> {
                    val eventId = event.optString("event_id")
                    val delta = event.optString("delta")
                    val startMs = event.optLong("start_ms", -1L)
                    val endMs = event.optLong("end_ms", -1L)
                    if (transcriptBuffer.append(eventId, delta, startMs, endMs)) {
                        scheduleVoiceInterruptionCheck(endMs)
                    }
                    status("Listening")
                }
                "session.delegation.created" -> {
                    val delegation = event.optJSONObject("delegation")
                    val delegationId = delegation?.optString("id").orEmpty()
                    val offsetMs = event.optLong("offset_ms", -1L)
                    if (delegation?.optString("target") == "client" && delegationId.isNotBlank() && offsetMs >= 0L) {
                        suppressAutomaticDelegationAcknowledgement(delegationId)
                        // Transcript deltas can be delivered just after the delegation marker.
                        scope.launch {
                            delay(350L)
                            handleClientDelegation(delegationId, offsetMs)
                        }
                    }
                }
                "session.usage.updated" -> {
                    val seconds = event.optJSONObject("usage")?.optInt("seconds", -1) ?: -1
                    if (seconds >= 0) status("Live AI connected · ${seconds}s used")
                }
                "session.closed" -> {
                    if (!sessionClosed.isCompleted) sessionClosed.complete(Unit)
                    endFromRemote()
                }
                "error" -> fail("Live AI reported an error")
            }
        }
    }

    /**
     * Watch only explicit cancellation phrases while a delegated phone task is
     * active. GPT-Live may choose not to create a client delegation for "stop",
     * so local transcript recognition provides an independent interruption path.
     * The check is debounced because transcript events arrive as partial deltas.
     */
    private fun scheduleVoiceInterruptionCheck(endMs: Long) {
        if (closing.get() || !delegatedCommandInProgress.get()) return
        interruptionWatchJob?.cancel()
        interruptionWatchJob = scope.launch {
            delay(1_100L)
            if (closing.get() || !delegatedCommandInProgress.get()) return@launch
            val instruction = transcriptBuffer.snapshotLatestUtteranceThrough(endMs)
            if (!LiveInterruptionCommand.isCancelInstruction(instruction)) return@launch
            ZenithOverlayService.cancelLiveDelegatedTask { cancelled ->
                if (cancelled) status("Phone task cancelled by voice")
            }
        }
    }

    /** Cancel GPT-Live's automatic spoken acknowledgement while ZENITH executes the task. */
    private fun suppressAutomaticDelegationAcknowledgement(delegationId: String) {
        val channel = eventChannel ?: return
        if (channel.state() != DataChannel.State.OPEN || closing.get()) return
        val message = JSONObject().apply {
            put("type", "session.thinking.append")
            put("event_id", UUID.randomUUID().toString())
            put("delegation_id", delegationId)
            put("content", "")
        }
        runCatching {
            channel.send(DataChannel.Buffer(ByteBuffer.wrap(message.toString().toByteArray(Charsets.UTF_8)), false))
        }.onFailure { status("Live AI acknowledgement could not be paused") }
    }

    private fun handleClientDelegation(delegationId: String, offsetMs: Long) {
        synchronized(delegationLock) {
            if (!handledDelegationIds.add(delegationId)) return
            while (handledDelegationIds.size > 128) {
                val oldest = handledDelegationIds.firstOrNull() ?: break
                handledDelegationIds.remove(oldest)
            }
        }
        val instruction = transcriptBuffer.takeLatestUtteranceThrough(offsetMs)
        if (instruction.isBlank()) {
            sendDelegationResult(delegationId, "I could not reliably capture your spoken instruction. Please repeat it.")
            return
        }
        // Safety interruption commands bypass the ordinary busy gate so the
        // user can cancel an in-flight task without admitting another action.
        if (LiveInterruptionCommand.isCancelInstruction(instruction)) {
            ZenithOverlayService.cancelLiveDelegatedTask { cancelled ->
                sendDelegationResult(
                    delegationId,
                    if (cancelled) "The active phone task has been cancelled. The live session remains available."
                    else "No active phone task was running. Use Stop to end the live session."
                )
            }
            return
        }
        if (!delegatedCommandInProgress.compareAndSet(false, true)) {
            sendDelegationResult(delegationId, "ZENITH is already processing another instruction. Please wait and repeat your request.")
            return
        }
        val recentAssistantContext = outputTranscriptBuffer.snapshotThrough(offsetMs)
        val accepted = ZenithOverlayService.handleLiveDelegatedCommand(
            instruction,
            recentAssistantContext
        ) { result ->
            delegatedCommandInProgress.set(false)
            sendDelegationResult(delegationId, result)
        }
        if (!accepted) {
            delegatedCommandInProgress.set(false)
            sendDelegationResult(delegationId, "ZENITH's phone-control service is not active. No action was started. Activate ZENITH and try again.")
        }
    }

    private fun sendDelegationResult(delegationId: String, content: String) {
        if (closing.get()) return
        val channel = eventChannel ?: return
        if (channel.state() != DataChannel.State.OPEN) return
        val message = JSONObject().apply {
            put("type", "session.commentary.append")
            put("event_id", UUID.randomUUID().toString())
            put("delegation_id", delegationId)
            put("content", content.take(1000))
        }
        runCatching {
            channel.send(DataChannel.Buffer(ByteBuffer.wrap(message.toString().toByteArray(Charsets.UTF_8)), false))
        }.onFailure { status("Could not return the ZENITH task result") }
    }

    fun start() {
        scope.launch {
            delay(MAX_SESSION_DURATION_MS)
            fail("Live session time limit reached")
        }
        scope.launch {
            try {
                status("Preparing live AI")
                initializeFactory()
                val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                this@ZenithRealtimePeer.displayManager = displayManager
                val initialGeometry = currentCaptureGeometry(displayManager)
                    ?: error("Could not read current display geometry")
                captureGeometry = initialGeometry
                val width = initialGeometry.width
                val height = initialGeometry.height

                val rtc = checkNotNull(factory)
                val configuration = PeerConnection.RTCConfiguration(
                    listOf(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
                ).apply {
                    sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                    bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
                }
                val connection = checkNotNull(rtc.createPeerConnection(configuration, peerEvents))
                peer = connection
                connection.setAudioPlayout(true)
                connection.setAudioRecording(true)

                val microphone = rtc.createAudioSource(MediaConstraints()).also { audioSource = it }
                audioTrack = rtc.createAudioTrack("zenith-microphone", microphone)
                checkNotNull(audioTrack).setEnabled(false)
                connection.addTrack(checkNotNull(audioTrack), listOf("zenith-audio"))

                val screen = rtc.createVideoSource(true).also { videoSource = it }
                screen.adaptOutputFormat(width, height, 10)
                videoTrack = rtc.createVideoTrack("zenith-screen", screen)
                connection.addTransceiver(
                    checkNotNull(videoTrack),
                    RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY)
                )

                eventChannel = connection.createDataChannel("oai-events", DataChannel.Init()).also {
                    it.registerObserver(dataObserver)
                }

                val capturer = ScreenCapturerAndroid(
                    projectionPermission,
                    object : MediaProjection.Callback() {
                        override fun onStop() {
                            fail("Screen sharing permission ended")
                        }
                    }
                )
                screenCapturer = capturer
                val helper = SurfaceTextureHelper.create("Zenith-Screen", checkNotNull(egl).eglBaseContext)
                textureHelper = helper
                capturer.initialize(helper, context, screen.capturerObserver)

                status("Negotiating live connection")
                val offer = ZenithSdpOperation().also {
                    connection.createOffer(it, MediaConstraints())
                }.await() ?: error("Could not create SDP offer")
                ZenithSdpOperation().also {
                    connection.setLocalDescription(it, offer)
                }.await()
                withTimeout(12_000L) { peerEvents.iceGathered.await() }
                val localSdp = checkNotNull(connection.localDescription).description
                val answer = ZenithRealtimeBrokerClient(context).createAnswer(localSdp)
                check(!closing.get()) { "Live session was stopped" }
                ZenithSdpOperation().also {
                    connection.setRemoteDescription(
                        it,
                        SessionDescription(SessionDescription.Type.ANSWER, answer.sdp)
                    )
                }.await()
                check(!closing.get()) { "Live session was stopped" }

                // WebRTC starts the Live session during SDP exchange. Wait for the
                // documented readiness event before sending microphone or screen media.
                status("Waiting for live AI")
                withTimeout(20_000L) { sessionStarted.await() }
                check(!closing.get()) { "Live session was stopped" }
                checkNotNull(audioTrack).setEnabled(true)
                checkNotNull(screenCapturer).startCapture(width, height, 10)
                displayManager.registerDisplayListener(displayListener, mainHandler)
                status("Live AI connected")
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                fail("Could not connect live AI")
            }
        }
    }

    private fun currentCaptureGeometry(manager: DisplayManager): ZenithCaptureGeometry? {
        val display = manager.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        display.getRealMetrics(metrics)
        return ZenithCaptureGeometry.create(metrics.widthPixels, metrics.heightPixels, display.rotation)
    }

    private fun refreshCaptureGeometry() {
        if (closing.get()) return
        val manager = displayManager ?: return
        val updated = currentCaptureGeometry(manager) ?: return
        if (updated == captureGeometry) return
        scope.launch {
            if (closing.get()) return@launch
            try {
                videoSource?.adaptOutputFormat(updated.width, updated.height, 10)
                screenCapturer?.changeCaptureFormat(updated.width, updated.height, 10)
                captureGeometry = updated
                status("Live AI screen orientation updated")
            } catch (_: Exception) {
                fail("Live screen could not adapt to display rotation")
            }
        }
    }

    fun stop() {
        if (!closing.compareAndSet(false, true)) return
        runCatching { onStopping() }
        scope.cancel()
        cleanupScope.launch {
            val finalized = closeRemoteSession()
            cleanup()
            mainHandler.post {
                onStatus(if (finalized) "Paused" else "Paused · session close unconfirmed")
            }
            worker.close()
            cleanupScope.cancel()
        }
    }

    private suspend fun closeRemoteSession(): Boolean {
        if (!sessionStarted.isCompleted) return false
        val channel = eventChannel ?: return false
        if (channel.state() != DataChannel.State.OPEN) return false
        val closeEvent = """{"type":"session.close","event_id":"zenith_close"}"""
        val sent = runCatching {
            channel.send(
                DataChannel.Buffer(
                    ByteBuffer.wrap(closeEvent.toByteArray(Charsets.UTF_8)),
                    false
                )
            )
        }.getOrDefault(false)
        if (!sent) return false
        return withTimeoutOrNull(4_000L) { sessionClosed.await(); true } ?: false
    }

    private fun endFromRemote() {
        if (!closing.compareAndSet(false, true)) return
        runCatching { onStopping() }
        scope.cancel()
        cleanupScope.launch {
            cleanup()
            mainHandler.post {
                onStatus("Live session ended")
                if (endedNotified.compareAndSet(false, true)) onEnded()
            }
            worker.close()
            cleanupScope.cancel()
        }
    }

    private fun fail(message: String) {
        if (!closing.compareAndSet(false, true)) return
        runCatching { onStopping() }
        scope.cancel()
        cleanupScope.launch {
            closeRemoteSession()
            cleanup()
            mainHandler.post {
                onStatus(message)
                if (endedNotified.compareAndSet(false, true)) onEnded()
            }
            worker.close()
            cleanupScope.cancel()
        }
    }

    private fun status(message: String) {
        if (!closing.get()) mainHandler.post { if (!closing.get()) onStatus(message) }
    }

    private fun initializeFactory() {
        companionInitialize(context)
        val eglBase = EglBase.create()
        egl = eglBase
        val audio = JavaAudioDeviceModule.builder(context.applicationContext).createAudioDeviceModule()
        audioDevice = audio
        factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audio)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()
    }

    private fun cleanup() {
        mainHandler.removeCallbacks(rotationRunnable)
        displayManager?.unregisterDisplayListener(displayListener)
        displayManager = null
        captureGeometry = null
        transcriptBuffer.clear()
        outputTranscriptBuffer.clear()
        runCatching { screenCapturer?.stopCapture() }
        screenCapturer?.dispose()
        screenCapturer = null
        eventChannel?.unregisterObserver()
        eventChannel?.close()
        eventChannel?.dispose()
        eventChannel = null
        peer?.close()
        peer?.dispose()
        peer = null
        audioTrack?.setEnabled(false)
        audioTrack?.dispose()
        audioTrack = null
        audioSource?.dispose()
        audioSource = null
        videoTrack?.dispose()
        videoTrack = null
        videoSource?.dispose()
        videoSource = null
        textureHelper?.dispose()
        textureHelper = null
        factory?.dispose()
        factory = null
        audioDevice?.release()
        audioDevice = null
        egl?.release()
        egl = null
    }

    private companion object {
        const val MAX_SESSION_DURATION_MS = 10 * 60 * 1000L
        @Volatile private var initialized = false
        @Synchronized fun companionInitialize(context: Context) {
            if (initialized) return
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions()
            )
            initialized = true
        }
    }
}
