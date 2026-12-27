package com.zenith.agent

import com.zenith.agent.live.ZenithFrameThrottle

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * User-consented Android screen capture foundation.
 *
 * This service only captures frames after MainActivity has received Android's
 * MediaProjection consent result. It does not hide capture, launch itself, or
 * transmit frames. A future transport may subscribe to ZenithLiveFrameBus.
 */
data class ZenithCapturedFrame(
    val jpeg: ByteArray,
    val width: Int,
    val height: Int,
    val capturedAtElapsedRealtimeMs: Long
)

object ZenithLiveFrameBus {
    @Volatile
    var listener: ((ZenithCapturedFrame) -> Unit)? = null
}

class ZenithScreenCaptureService : Service() {

    companion object {
        const val ACTION_START = "com.zenith.agent.live.START_CAPTURE"
        const val ACTION_STOP = "com.zenith.agent.live.STOP_CAPTURE"
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_PERMISSION_DATA = "projection_permission_data"
        private const val CHANNEL_ID = "zenith_live_screen"
        private const val NOTIFICATION_ID = 202
        private const val FRAME_JPEG_QUALITY = 72
        private const val FRAME_INTERVAL_MS = 100L // Cap capture processing at 10 FPS until transport negotiates pacing.
    }

    private val stopped = AtomicBoolean(false)
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private val frameThrottle = ZenithFrameThrottle(FRAME_INTERVAL_MS)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCapture(stopProjection = true)
                stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (projection != null) return START_NOT_STICKY
                startForegroundCompat()
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                val permissionData = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(EXTRA_PERMISSION_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_PERMISSION_DATA)
                }
                if (resultCode != android.app.Activity.RESULT_OK || permissionData == null) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                startCapture(resultCode, permissionData, startId)
                return START_NOT_STICKY
            }
            else -> {
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }
    }

    private fun startCapture(resultCode: Int, permissionData: Intent, startId: Int) {
        try {
            // A rapid restart can reuse this Service instance before onDestroy.
            // Re-arm its stop guard for the new, separately consented projection.
            stopped.set(false)
            frameThrottle.reset()
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mediaProjection = manager.getMediaProjection(resultCode, permissionData)
                ?: throw IllegalStateException("Android did not provide a screen projection")
            projection = mediaProjection

            val metrics = resources.displayMetrics
            val width = metrics.widthPixels.coerceAtLeast(1)
            val height = metrics.heightPixels.coerceAtLeast(1)
            val densityDpi = metrics.densityDpi.coerceAtLeast(1)

            val thread = HandlerThread("ZenithScreenCapture").apply { start() }
            captureThread = thread
            val handler = Handler(thread.looper)
            captureHandler = handler

            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            reader.setOnImageAvailableListener({ source ->
                val image = try {
                    source.acquireLatestImage()
                } catch (_: Exception) {
                    null
                } ?: return@setOnImageAvailableListener
                processImage(image)
            }, handler)

            val callback = object : MediaProjection.Callback() {
                override fun onStop() {
                    // Ignore a late callback from a projection that has already
                    // been replaced by a newly consented capture session.
                    if (projection !== mediaProjection) return
                    stopCapture(stopProjection = false)
                    stopSelf()
                }
            }
            projectionCallback = callback
            mediaProjection.registerCallback(callback, handler)

            virtualDisplay = mediaProjection.createVirtualDisplay(
                "ZENITH live screen",
                width,
                height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            ) ?: throw IllegalStateException("Could not create virtual display")
            ZenithOverlayService.updateStatus("Screen capture active — AI transport not connected")
        } catch (_: Exception) {
            stopCapture(stopProjection = true)
            stopSelf(startId)
        }
    }

    private fun processImage(image: Image) {
        try {
            // Do not spend CPU and memory encoding frames when no transport is subscribed.
            val frameListener = ZenithLiveFrameBus.listener ?: return
            val now = SystemClock.elapsedRealtime()
            if (!frameThrottle.shouldProcess(now)) return

            val plane = image.planes.firstOrNull() ?: return
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            if (pixelStride <= 0 || rowStride <= 0) return

            val rowPadding = (rowStride - pixelStride * image.width).coerceAtLeast(0)
            val paddedWidth = image.width + rowPadding / pixelStride
            val padded = Bitmap.createBitmap(
                paddedWidth,
                image.height,
                Bitmap.Config.ARGB_8888
            )
            try {
                buffer.rewind()
                padded.copyPixelsFromBuffer(buffer)
                val frameBitmap = if (paddedWidth == image.width) {
                    padded
                } else {
                    Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
                }
                try {
                    val bytes = ByteArrayOutputStream()
                    if (!frameBitmap.compress(Bitmap.CompressFormat.JPEG, FRAME_JPEG_QUALITY, bytes)) {
                        return
                    }
                    val frame = ZenithCapturedFrame(
                        jpeg = bytes.toByteArray(),
                        width = frameBitmap.width,
                        height = frameBitmap.height,
                        capturedAtElapsedRealtimeMs = now
                    )
                    runCatching { frameListener.invoke(frame) }
                } finally {
                    if (frameBitmap !== padded) frameBitmap.recycle()
                }
            } finally {
                padded.recycle()
            }
        } catch (_: Exception) {
            // A malformed or transient frame is dropped; capture remains alive.
        } finally {
            image.close()
        }
    }

    private fun startForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ZENITH live screen session",
                NotificationManager.IMPORTANCE_LOW
            )
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
        val stopIntent = Intent(this, ZenithScreenCaptureService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            203,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("ZENITH screen sharing is active")
            .setContentText("Tap Stop to end screen capture")
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPendingIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopCapture(stopProjection: Boolean) {
        if (!stopped.compareAndSet(false, true)) return
        imageReader?.setOnImageAvailableListener(null, null)
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        projectionCallback?.let { callback ->
            runCatching { projection?.unregisterCallback(callback) }
        }
        projectionCallback = null
        val currentProjection = projection
        projection = null
        if (stopProjection) runCatching { currentProjection?.stop() }
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        ZenithOverlayService.updateStatus("Paused")
    }

    override fun onDestroy() {
        stopCapture(stopProjection = true)
        super.onDestroy()
    }
}
