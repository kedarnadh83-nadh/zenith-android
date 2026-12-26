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
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * Minimal activation surface for ZENITH.
 *
 * Tap the central control to start a voice session.
 * Long-press it to configure the online AI endpoint and model.
 */
class MainActivity : AppCompatActivity() {

    private var pulseAnimator: ObjectAnimator? = null
    private var haloView: View? = null
    private var circleView: FrameLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (intent?.action == Intent.ACTION_ASSIST) {
            startZenithVoice()
            finish()
            return
        }

        buildHomeScreen()
    }

    override fun onResume() {
        super.onResume()
        refreshAccessibilityDescription()
    }

    override fun onDestroy() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        super.onDestroy()
    }

    private fun buildHomeScreen() {
        val backgroundColor = Color.rgb(246, 248, 251)
        window.statusBarColor = backgroundColor
        window.navigationBarColor = backgroundColor
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }

        val density = resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        val root = FrameLayout(this).apply {
            setBackgroundColor(backgroundColor)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        val stage = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(260), dp(260), Gravity.CENTER)
            clipChildren = false
            clipToPadding = false
        }

        val halo = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(228), dp(228), Gravity.CENTER)
            background = ovalDrawable(Color.rgb(229, 236, 246))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        haloView = halo

        val outerRing = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(190), dp(190), Gravity.CENTER)
            background = ovalDrawable(Color.TRANSPARENT, Color.rgb(222, 229, 239), dp(1))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        val circle = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(150), dp(150), Gravity.CENTER)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.WHITE, Color.rgb(235, 241, 249))
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(1), Color.rgb(218, 227, 239))
            }
            elevation = dp(12).toFloat()
            isClickable = true
            isFocusable = true
            contentDescription = "Activate ZENITH voice assistant. Long press for settings."
            setOnClickListener { activateZenith() }
            setOnLongClickListener {
                showAiSettings()
                true
            }
        }
        circleView = circle

        val core = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER)
            background = ovalDrawable(Color.rgb(37, 99, 235))
            elevation = dp(2).toFloat()
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        // A restrained inner glow and a single blue activation core.
        val innerGlow = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(54), dp(54), Gravity.CENTER)
            background = ovalDrawable(Color.rgb(226, 236, 252))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        circle.addView(innerGlow)
        circle.addView(core)
        stage.addView(halo)
        stage.addView(outerRing)
        stage.addView(circle)
        root.addView(stage)
        setContentView(root)

        pulseAnimator = ObjectAnimator.ofPropertyValuesHolder(
            halo,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.94f, 1.06f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.94f, 1.06f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.58f, 0.95f)
        ).apply {
            duration = 2400L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun ovalDrawable(
        fillColor: Int,
        strokeColor: Int? = null,
        strokeWidth: Int = 0
    ) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fillColor)
        if (strokeColor != null && strokeWidth > 0) {
            setStroke(strokeWidth, strokeColor)
        }
    }

    private fun refreshAccessibilityDescription() {
        val overlayGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            Settings.canDrawOverlays(this)
        val micGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val accessibilityEnabled = ZenithAccessibilityService.instance != null

        circleView?.contentDescription = when {
            !overlayGranted -> "ZENITH needs display-over-other-apps permission. Tap to set it up."
            !micGranted -> "ZENITH needs microphone permission. Tap to set it up."
            !accessibilityEnabled -> "ZENITH needs Accessibility permission. Tap to set it up."
            else -> "Activate ZENITH voice assistant. Long press for AI settings."
        }
    }

    private fun activateZenith() {
        val overlayGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            Settings.canDrawOverlays(this)
        if (!overlayGranted) {
            Toast.makeText(this, "Allow ZENITH to display over other apps", Toast.LENGTH_LONG).show()
            openOverlaySettings()
            return
        }

        val micGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!micGranted) {
            requestMicrophonePermission()
            return
        }

        if (ZenithAccessibilityService.instance == null) {
            Toast.makeText(this, "Enable ZENITH in Accessibility settings", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }

        startZenithVoice()
        moveTaskToBack(true)
    }

    private fun requestMicrophonePermission() {
        val permissions = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        ActivityCompat.requestPermissions(this, permissions.toTypedArray(), REQUEST_MIC)
    }

    private fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }
            .onFailure {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            }
    }

    private fun startZenithVoice() {
        val serviceIntent = Intent(this, ZenithOverlayService::class.java).apply {
            action = ZenithOverlayService.ACTION_START
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
        } catch (_: Exception) {
            Toast.makeText(this, "ZENITH could not start. Check its permissions.", Toast.LENGTH_LONG).show()
        }
    }

    private fun showAiSettings() {
        val prefs = getSharedPreferences("zenith_prefs", Context.MODE_PRIVATE)
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }

        fun field(label: String, value: String, inputType: Int): EditText =
            EditText(this).apply {
                hint = label
                setText(value)
                this.inputType = inputType
                textSize = 14f
                setSingleLine(true)
            }

        val url = field(
            "AI API endpoint",
            prefs.getString("api_url", "https://openrouter.ai/api/v1/chat/completions").orEmpty(),
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        )
        val key = field(
            "Private API key",
            prefs.getString("api_key", "").orEmpty(),
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        val model = field(
            "Model name",
            prefs.getString("model", "gpt-4o-mini").orEmpty(),
            android.text.InputType.TYPE_CLASS_TEXT
        )

        listOf(url, key, model).forEach { edit ->
            edit.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            panel.addView(edit)
        }

        val title = TextView(this).apply {
            text = "ZENITH settings"
            textSize = 19f
            setTextColor(Color.rgb(15, 23, 42))
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, 0, 0, dp(12))
        }

        panel.addView(title, 0)
        AlertDialog.Builder(this)
            .setView(panel)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit()
                    .putString("api_url", url.text.toString().trim())
                    .putString("api_key", key.text.toString().trim())
                    .putString("model", model.text.toString().trim().ifEmpty { "gpt-4o-mini" })
                    .apply()
                Toast.makeText(this, "AI settings saved on this phone", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    companion object {
        private const val REQUEST_MIC = 10
    }
}
