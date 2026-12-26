package com.zenith.agent

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var setupStrip: LinearLayout
    private lateinit var dotOverlay: TextView
    private lateinit var dotControl: TextView
    private lateinit var dotMic: TextView
    private var pulseAnim: ObjectAnimator? = null
    private var uiReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (intent?.action == Intent.ACTION_ASSIST) {
            launchZenithVoice()
            finish()
            return
        }

        val bgHex = "#F4F6F9"
        window.statusBarColor = Color.parseColor(bgHex)
        window.navigationBarColor = Color.parseColor(bgHex)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }

        val prefs = getSharedPreferences("zenith_prefs", Context.MODE_PRIVATE)
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor(bgHex))
        }

        val drawerBtn = TextView(this).apply {
            text = "⋯"
            textSize = 22f
            setTextColor(Color.parseColor("#64748B"))
            setPadding(px(14), px(8), px(14), px(8))
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = px(32)
                marginEnd = px(16)
            }
        }

        val centerStage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        val circleStage = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(px(236), px(236))
            clipChildren = false
            clipToPadding = false
            isClickable = true
            isFocusable = true
            setOnClickListener { onCircleTap() }
        }

        val halo = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(px(208), px(208), Gravity.CENTER)
            isClickable = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E8EEF6"))
            }
        }

        val voiceCircle = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(px(156), px(156), Gravity.CENTER)
            elevation = 14f * dp
            isClickable = false
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#FFFFFF"), Color.parseColor("#EEF2F7"))
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(px(1), Color.parseColor("#D8E0EC"))
            }
        }

        val innerDot = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER)
            isClickable = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2563EB"))
            }
        }
        voiceCircle.addView(innerDot)
        circleStage.addView(halo)
        circleStage.addView(voiceCircle)

        pulseAnim = ObjectAnimator.ofPropertyValuesHolder(
            halo,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.92f, 1.08f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.92f, 1.08f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.55f, 1.0f)
        ).apply {
            duration = 2200L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }

        setupStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, px(24), 0, 0)
        }
        dotOverlay = miniDot("Overlay", dp) { openOverlaySettings() }
        dotControl = miniDot("Control", dp) { openAccessibilitySettings() }
        dotMic = miniDot("Mic", dp) { requestMic() }
        setupStrip.addView(dotOverlay)
        setupStrip.addView(dotControl)
        setupStrip.addView(dotMic)

        centerStage.addView(circleStage)
        centerStage.addView(setupStrip)

        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            elevation = 20f * dp
            setPadding(px(22), px(22), px(22), px(28))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadii = floatArrayOf(26f*dp,26f*dp,26f*dp,26f*dp,0f,0f,0f,0f)
                setStroke(px(1), Color.parseColor("#E2E8F0"))
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        val urlInput = sheetField("Free AI API URL", prefs.getString("api_url", "https://openrouter.ai/api/v1/chat/completions").orEmpty(), dp)
        val keyInput = sheetField("Free API key", prefs.getString("api_key", "").orEmpty(), dp)
        val modelInput = sheetField("Model", prefs.getString("model", "gpt-4o-mini").orEmpty(), dp)
        val saveBtn = TextView(this).apply {
            text = "Save"
            textSize = 14f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, px(12), 0, px(12))
            isClickable = true
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                cornerRadius = 999f
            }
            setOnClickListener {
                prefs.edit()
                    .putString("api_url", urlInput.text.toString().trim())
                    .putString("api_key", keyInput.text.toString().trim())
                    .putString("model", modelInput.text.toString().trim().ifEmpty { "gpt-4o-mini" })
                    .apply()
                sheet.visibility = View.GONE
                Toast.makeText(this@MainActivity, "Saved", Toast.LENGTH_SHORT).show()
            }
        }
        listOf(urlInput, keyInput, modelInput, saveBtn).forEach { sheet.addView(it) }

        drawerBtn.setOnClickListener {
            sheet.visibility = if (sheet.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        root.addView(centerStage)
        root.addView(drawerBtn)
        root.addView(sheet)
        setContentView(root)
        uiReady = true
    }

    override fun onResume() {
        super.onResume()
        if (uiReady) refreshStatus()
    }

    override fun onDestroy() {
        pulseAnim?.cancel()
        super.onDestroy()
    }

    private fun onCircleTap() {
        val overlayOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
        val micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val controlOk = ZenithAccessibilityService.instance != null

        when {
            !overlayOk -> {
                Toast.makeText(this, "Turn ON Overlay for Zenith", Toast.LENGTH_LONG).show()
                openOverlaySettings()
            }
            !micOk -> {
                Toast.makeText(this, "Allow Mic permission", Toast.LENGTH_LONG).show()
                requestMic()
            }
            !controlOk -> {
                Toast.makeText(this, "Turn ON Zenith in Accessibility", Toast.LENGTH_LONG).show()
                openAccessibilitySettings()
            }
            else -> {
                Toast.makeText(this, "Listening", Toast.LENGTH_SHORT).show()
                launchZenithVoice()
                moveTaskToBack(true)
            }
        }
    }

    private fun openOverlaySettings() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
        }
    }

    private fun openAccessibilitySettings() {
        Toast.makeText(this, "Find Zenith and turn it ON", Toast.LENGTH_LONG).show()
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun requestMic() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        ActivityCompat.requestPermissions(this, perms.toTypedArray(), 10)
    }

    private fun refreshStatus() {
        val overlayOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
        val controlOk = ZenithAccessibilityService.instance != null
        val micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        dotOverlay.setTextColor(Color.parseColor(if (overlayOk) "#2563EB" else "#94A3B8"))
        dotControl.setTextColor(Color.parseColor(if (controlOk) "#2563EB" else "#94A3B8"))
        dotMic.setTextColor(Color.parseColor(if (micOk) "#2563EB" else "#94A3B8"))
        setupStrip.visibility = if (overlayOk && controlOk && micOk) View.GONE else View.VISIBLE
    }

    private fun miniDot(label: String, dp: Float, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = "• $label"
            textSize = 12f
            isClickable = true
            setPadding((10*dp).toInt(), (4*dp).toInt(), (10*dp).toInt(), (4*dp).toInt())
            setOnClickListener { onClick() }
        }

    private fun sheetField(hintText: String, value: String, dp: Float): EditText =
        EditText(this).apply {
            hint = hintText
            setText(value)
            textSize = 13.5f
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.parseColor("#0F172A"))
            setPadding((14*dp).toInt(), (11*dp).toInt(), (14*dp).toInt(), (11*dp).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F8FAFC"))
                cornerRadius = 14f * dp
                setStroke((1*dp).toInt(), Color.parseColor("#CBD5E1"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10*dp).toInt() }
        }

    private fun launchZenithVoice() {
        val intent = Intent(this, ZenithOverlayService::class.java).apply {
            action = ZenithOverlayService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }
}
