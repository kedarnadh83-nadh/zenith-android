package com.zenith.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.PendingIntent
import android.content.pm.ServiceInfo
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.animation.ObjectAnimator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat

/**
 * ZENITH's minimal floating status indicator.
 *
 * The pill is deliberately display-only: no buttons, text fields, or
 * confirmation controls are placed over other apps. Sensitive actions
 * remain paused by the agent instead of being approved from the overlay.
 */
class ZenithOverlayService : Service() {

    companion object {
        const val ACTION_START = "com.zenith.agent.START"
        const val ACTION_STOP = "com.zenith.agent.STOP"
        const val ACTION_STOP_READING = "com.zenith.agent.STOP_READING"
        private const val CHANNEL_ID = "zenith_hud"

        @Volatile
        private var active: ZenithOverlayService? = null

        fun updateStatus(text: String) {
            active?.mainHandler?.post { active?.renderStatus(text) }
        }

        /** Pause local speech capture while keeping the command engine alive. */
        fun pauseVoiceForLiveSession(): Boolean =
            active?.engine?.pauseForLiveSession() ?: false

        /** Resume local listening only if it was active before GPT-Live started. */
        fun resumeVoiceAfterLiveSession() {
            active?.engine?.resumeVoiceAfterLiveSession()
        }

        /** Route a client-delegated GPT-Live instruction into the existing agent engine. */
        fun handleLiveDelegatedCommand(
            command: String,
            recentAssistantContext: String,
            onComplete: (String) -> Unit
        ): Boolean = active?.engine?.handleLiveDelegatedCommand(
            command, recentAssistantContext, onComplete
        ) ?: false

        /** Cancel any in-flight phone task when its live control session ends. */
        fun endLiveSession() {
            val service = active ?: return
            service.mainHandler.post { service.engine?.endLiveSession() }
        }

        /** Route an explicit spoken interruption to the active delegated task. */
        fun cancelLiveDelegatedTask(onComplete: (Boolean) -> Unit) {
            val service = active
            if (service == null) {
                onComplete(false)
                return
            }
            service.mainHandler.post {
                onComplete(service.engine?.cancelLiveDelegatedTask() == true)
            }
        }

        fun highlightBounds(rect: Rect) {
            active?.mainHandler?.post { active?.highlightView?.showRect(rect) }
        }

        /**
         * Sensitive actions are never approved by the floating pill.
         * The callback is intentionally not invoked.
         */
        fun promptConfirm(label: String, onApprove: () -> Unit) {
            active?.mainHandler?.post {
                active?.renderStatus("Paused")
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var windowManager: WindowManager
    private var pillView: LinearLayout? = null
    private var statusLabel: TextView? = null
    private var statusDot: View? = null
    private var highlightView: HighlightRingView? = null
    private var listeningPulse: ObjectAnimator? = null
    private var engine: ZenithAgentEngine? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        active = this
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startForegroundCompat()
        attachHighlightLayer()
        attachStatusPill()
        engine = ZenithAgentEngine(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_READING) {
            val stopped = ZenithSpeechOutput.stopActive()
            updateStatus(if (stopped) "Paused" else "Listening")
            return START_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            engine?.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        engine?.listenByVoice()
        return START_STICKY
    }

    override fun onDestroy() {
        engine?.stop()
        listeningPulse?.cancel()
        pillView?.let { runCatching { windowManager.removeView(it) } }
        highlightView?.let { runCatching { windowManager.removeView(it) } }
        pillView = null
        highlightView = null
        statusLabel = null
        statusDot = null
        active = null
        super.onDestroy()
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun attachHighlightLayer() {
        val ring = HighlightRingView(this)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        windowManager.addView(ring, params)
        highlightView = ring
    }

    private fun attachStatusPill() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(15), dp(9), dp(15), dp(9))
            background = GradientDrawable().apply {
                setColor(Color.argb(242, 20, 27, 40))
                cornerRadius = dp(30).toFloat()
                setStroke(dp(1), Color.argb(55, 255, 255, 255))
            }
            elevation = dp(8).toFloat()
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = "ZENITH status"
        }

        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                marginEnd = dp(9)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(96, 165, 250))
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        val label = TextView(this).apply {
            text = "Listening"
            setTextColor(Color.WHITE)
            textSize = 12f
            letterSpacing = 0.015f
            includeFontPadding = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        container.addView(dot)
        container.addView(label)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = safeTopInset() + dp(8)
        }

        windowManager.addView(container, params)
        pillView = container
        statusLabel = label
        statusDot = dot
        renderStatus("Listening")
    }

    /**
     * Position below system status/cutout safe area rather than using a
     * fixed y-coordinate that can overlap different camera layouts.
     */
    private fun safeTopInset(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return runCatching {
                val insets = windowManager.currentWindowMetrics.windowInsets
                insets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
                ).top
            }.getOrDefault(statusBarHeight())
        }
        return statusBarHeight()
    }

    private fun statusBarHeight(): Int {
        val resourceId = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resourceId > 0) resources.getDimensionPixelSize(resourceId) else {
            (24 * resources.displayMetrics.density).toInt()
        }
    }

    private fun renderStatus(rawStatus: String) {
        val status = when (rawStatus.trim().lowercase()) {
            "listening" -> "Listening"
            "thinking" -> "Thinking"
            "done" -> "Done"
            "paused", "pause" -> "Paused"
            "offline" -> "Offline"
            "allow mic" -> "Allow mic"
            "connect ai" -> "Connect AI"
            "enable access" -> "Enable access"
            "retry" -> "Retry"
            else -> rawStatus.trim().ifEmpty { "Listening" }
        }

        statusLabel?.text = status
        val dotColor = when (status) {
            "Listening" -> Color.rgb(96, 165, 250)
            "Thinking" -> Color.rgb(196, 181, 253)
            "Done" -> Color.rgb(74, 222, 128)
            "Paused", "Offline", "Allow mic", "Connect AI", "Enable access", "Retry" ->
                Color.rgb(251, 191, 36)
            else -> Color.rgb(148, 163, 184)
        }
        (statusDot?.background as? GradientDrawable)?.setColor(dotColor)

        if (status == "Listening") {
            if (listeningPulse == null) {
                listeningPulse = ObjectAnimator.ofFloat(statusDot, View.ALPHA, 0.45f, 1f).apply {
                    duration = 850L
                    repeatCount = ObjectAnimator.INFINITE
                    repeatMode = ObjectAnimator.REVERSE
                    interpolator = AccelerateDecelerateInterpolator()
                    start()
                }
            }
        } else {
            listeningPulse?.cancel()
            listeningPulse = null
            statusDot?.alpha = 1f
        }
    }

    private fun startForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ZENITH voice session",
                NotificationManager.IMPORTANCE_LOW
            )
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("ZENITH is active")
            .setContentText("Voice session running")
            .setOngoing(true)
            .addAction(
                android.R.drawable.ic_media_pause,
                "Stop speech",
                PendingIntent.getService(
                    this,
                    102,
                    Intent(this, ZenithOverlayService::class.java).setAction(ACTION_STOP_READING),
                    PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
                )
            )
            .build()
        when {
            Build.VERSION.SDK_INT >= 34 -> startForeground(
                101,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> startForeground(
                101,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
            else -> startForeground(101, notification)
        }
    }

    private class HighlightRingView(context: Context) : View(context) {
        private var target: Rect? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(220, 96, 165, 250)
            style = Paint.Style.STROKE
            strokeWidth = 4f * context.resources.displayMetrics.density
        }
        private val clearTask = Runnable {
            target = null
            invalidate()
        }

        fun showRect(rect: Rect) {
            target = Rect(rect)
            invalidate()
            removeCallbacks(clearTask)
            postDelayed(clearTask, 1300L)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val bounds = target ?: return
            val density = resources.displayMetrics.density
            canvas.drawRoundRect(
                bounds.left.toFloat() - 6f * density,
                bounds.top.toFloat() - 6f * density,
                bounds.right.toFloat() + 6f * density,
                bounds.bottom.toFloat() + 6f * density,
                14f * density,
                14f * density,
                paint
            )
        }
    }
}
