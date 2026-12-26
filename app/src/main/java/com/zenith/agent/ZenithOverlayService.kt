package com.zenith.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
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
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat

class ZenithOverlayService : Service() {

    companion object {
        const val ACTION_START = "com.zenith.agent.START"
        const val ACTION_STOP = "com.zenith.agent.STOP"
        private const val CHANNEL_ID = "zenith_hud"

        @Volatile
        private var active: ZenithOverlayService? = null

        fun updateStatus(text: String) {
            active?.mainHandler?.post { active?.statusLabel?.text = text }
        }

        fun highlightBounds(rect: Rect) {
            active?.mainHandler?.post { active?.highlightView?.showRect(rect) }
        }

        fun promptConfirm(label: String, onApprove: () -> Unit) {
            active?.mainHandler?.post { active?.showConfirmAction(label, onApprove) }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var pillView: LinearLayout? = null
    private var statusLabel: TextView? = null
    private var confirmBtn: TextView? = null
    private var highlightView: HighlightRingView? = null
    private var engine: ZenithAgentEngine? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        active = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startForegroundCompat()
        attachHighlightLayer()
        attachTopCenterPill()
        engine = ZenithAgentEngine(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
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
        pillView?.let { runCatching { wm.removeView(it) } }
        highlightView?.let { runCatching { wm.removeView(it) } }
        active = null
        super.onDestroy()
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE

    private fun attachHighlightLayer() {
        val ring = HighlightRingView(this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        wm.addView(ring, lp)
        highlightView = ring
    }

    private fun attachTopCenterPill() {
        val dp = resources.displayMetrics.density
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (7 * dp).toInt(), (10 * dp).toInt(), (7 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6121417"))
                cornerRadius = 999f
                setStroke((1 * dp).toInt(), Color.parseColor("#44FFFFFF"))
            }
        }

        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams((7 * dp).toInt(), (7 * dp).toInt()).apply {
                marginEnd = (8 * dp).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E5E7EB"))
            }
        }

        val label = TextView(this).apply {
            text = "Listening"
            setTextColor(Color.WHITE)
            textSize = 12.5f
            setOnClickListener { engine?.listenByVoice() }
        }

        val confirm = TextView(this).apply {
            visibility = View.GONE
            setTextColor(Color.parseColor("#FDE047"))
            textSize = 12f
            setPadding((10 * dp).toInt(), 0, (4 * dp).toInt(), 0)
        }

        val stopBtn = TextView(this).apply {
            text = "Stop"
            setTextColor(Color.parseColor("#D4D4D8"))
            textSize = 12f
            setPadding((12 * dp).toInt(), 0, (4 * dp).toInt(), 0)
            setOnClickListener {
                engine?.stop()
                stopSelf()
            }
        }

        container.addView(dot)
        container.addView(label)
        container.addView(confirm)
        container.addView(stopBtn)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = (36 * dp).toInt()
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (event.rawX - downX).toInt()
                    params.y = startY + (event.rawY - downY).toInt()
                    wm.updateViewLayout(container, params)
                    true
                }
                else -> false
            }
        }

        wm.addView(container, params)
        pillView = container
        statusLabel = label
        confirmBtn = confirm
    }

    private fun showConfirmAction(label: String, onApprove: () -> Unit) {
        statusLabel?.text = "Confirm \"$label\""
        confirmBtn?.apply {
            text = "Allow"
            visibility = View.VISIBLE
            setOnClickListener {
                visibility = View.GONE
                onApprove()
            }
        }
    }

    private fun startForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Zenith Active Pill",
                NotificationManager.IMPORTANCE_LOW
            )
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(ch)
        }
        val note: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Zenith")
            .setContentText("Listening")
            .setOngoing(true)
            .build()
        startForeground(101, note)
    }

    private class HighlightRingView(context: Context) : View(context) {
        private var target: Rect? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E5E7EB")
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        private val clearTask = Runnable {
            target = null
            invalidate()
        }

        fun showRect(rect: Rect) {
            target = Rect(rect)
            invalidate()
            removeCallbacks(clearTask)
            postDelayed(clearTask, 1200L)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val r = target ?: return
            canvas.drawRoundRect(
                r.left.toFloat() - 6f,
                r.top.toFloat() - 6f,
                r.right.toFloat() + 6f,
                r.bottom.toFloat() + 6f,
                18f,
                18f,
                paint
            )
        }
    }
}
