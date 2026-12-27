package com.zenith.agent

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.app.Activity
import android.media.projection.MediaProjectionManager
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
import androidx.activity.result.contract.ActivityResultContracts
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

    // Screen capture is requested only after the user explicitly taps the
    // dedicated live-session control. Android displays its own consent UI.
    private val liveSessionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val permissionData = result.data
            if (result.resultCode == Activity.RESULT_OK && permissionData != null) {
                // Keep the existing command engine alive, but release its local
                // SpeechRecognizer so GPT-Live is the only microphone consumer.
                if (!ZenithOverlayService.pauseVoiceForLiveSession()) {
                    Toast.makeText(this, "Start ZENITH first and finish any active task before starting live mode", Toast.LENGTH_LONG).show()
                    return@registerForActivityResult
                }
                val liveIntent = Intent(this, ZenithRealtimeService::class.java).apply {
                    action = ZenithRealtimeService.ACTION_START
                    putExtra(ZenithRealtimeService.EXTRA_PERMISSION_DATA, permissionData)
                }
                try {
                    ContextCompat.startForegroundService(this, liveIntent)
                    Toast.makeText(this, "Starting user-approved live AI session", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {
                    ZenithOverlayService.resumeVoiceAfterLiveSession()
                    Toast.makeText(this, "ZENITH could not start the live session", Toast.LENGTH_LONG).show()
                }
            } else {
                Toast.makeText(this, "Live screen sharing was not started", Toast.LENGTH_SHORT).show()
            }
        }

    private val screenCaptureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val permissionData = result.data
            if (result.resultCode == Activity.RESULT_OK && permissionData != null) {
                val captureIntent = Intent(this, ZenithScreenCaptureService::class.java).apply {
                    action = ZenithScreenCaptureService.ACTION_START
                    putExtra(ZenithScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                    putExtra(ZenithScreenCaptureService.EXTRA_PERMISSION_DATA, permissionData)
                }
                try {
                    ContextCompat.startForegroundService(this, captureIntent)
                    Toast.makeText(this, "Screen capture started. Live AI transport is not connected yet.", Toast.LENGTH_LONG).show()
                } catch (_: Exception) {
                    Toast.makeText(this, "ZENITH could not start screen sharing", Toast.LENGTH_LONG).show()
                }
            } else {
                Toast.makeText(this, "Screen sharing was not started", Toast.LENGTH_SHORT).show()
            }
        }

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

        val liveButton = TextView(this).apply {
            text = "Start screen capture"
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.rgb(30, 64, 110))
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(13), dp(22), dp(13))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), Color.rgb(205, 218, 236))
            }
            isClickable = true
            isFocusable = true
            contentDescription = "Start user-approved screen capture; live AI connection is not available yet"
            setOnClickListener { requestLiveScreenCapture() }
        }
        root.addView(
            liveButton,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = dp(54)
            }
        )

        val liveAiButton = TextView(this).apply {
            text = "Start live AI session"
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(13), dp(22), dp(13))
            background = GradientDrawable().apply {
                setColor(Color.rgb(37, 99, 235))
                cornerRadius = dp(28).toFloat()
            }
            isClickable = true
            isFocusable = true
            contentDescription = "Start a user-approved live AI session with screen and microphone sharing"
            setOnClickListener { requestLiveAiSession() }
        }
        root.addView(
            liveAiButton,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = dp(112)
            }
        )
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

    private var pendingLiveAiPermission = false

    private fun requestLiveAiSession() {
        val prefs = getSharedPreferences("zenith_prefs", Context.MODE_PRIVATE)
        val brokerUrl = prefs.getString("live_broker_url", "").orEmpty()
        val brokerToken = ZenithSecretStore(this).getBrokerToken()
        if (ZenithRealtimeBrokerConfig.parse(brokerUrl, brokerToken) == null) {
            Toast.makeText(this, "Configure a trusted live broker in ZENITH settings first", Toast.LENGTH_LONG).show()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingLiveAiPermission = true
            requestMicrophonePermission()
            return
        }
        launchLiveAiConsent()
    }

    private fun launchLiveAiConsent() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        liveSessionLauncher.launch(manager.createScreenCaptureIntent())
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_MIC && pendingLiveAiPermission) {
            pendingLiveAiPermission = false
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                launchLiveAiConsent()
            } else {
                Toast.makeText(this, "Microphone permission is required for live voice", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun requestLiveScreenCapture() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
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
        val secretStore = ZenithSecretStore(this)
        val key = field(
            "Private API key",
            secretStore.getApiKey(),
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        val model = field(
            "Model name",
            prefs.getString("model", "gpt-4o-mini").orEmpty(),
            android.text.InputType.TYPE_CLASS_TEXT
        )
        val brokerUrl = field(
            "Live broker HTTPS URL (optional)",
            prefs.getString("live_broker_url", "").orEmpty(),
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        )
        val brokerToken = field(
            "Live broker access token (optional)",
            secretStore.getBrokerToken(),
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        )

        listOf(url, key, model, brokerUrl, brokerToken).forEach { edit ->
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
                val liveUrl = brokerUrl.text.toString().trim()
                val liveToken = brokerToken.text.toString().trim()
                if (liveUrl.isNotBlank() && ZenithRealtimeBrokerConfig.parse(liveUrl, liveToken) == null) {
                    Toast.makeText(this, "Live broker needs an HTTPS /api/session URL and a 32+ character token", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val keySaved = secretStore.saveApiKey(key.text.toString())
                val brokerSaved = secretStore.saveBrokerToken(
                    if (liveUrl.isBlank()) "" else liveToken
                )
                if (!keySaved || !brokerSaved) {
                    Toast.makeText(this, "Could not securely save credentials", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                prefs.edit()
                    .putString("api_url", url.text.toString().trim())
                    .putString("model", model.text.toString().trim().ifEmpty { "gpt-4o-mini" })
                    .putString("live_broker_url", liveUrl)
                    .apply()
                Toast.makeText(this, "AI settings saved securely on this phone", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    companion object {
        private const val REQUEST_MIC = 10
    }
}
