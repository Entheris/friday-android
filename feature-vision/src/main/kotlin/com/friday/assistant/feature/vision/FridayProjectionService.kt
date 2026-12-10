package com.friday.assistant.feature.vision

import android.app.Activity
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
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.friday.assistant.core.common.VisualSource
import java.util.UUID

/**
 * Lifecycle-hardened screen capture foreground service for Android 8.0 (API 26) through Android 16/17 (API 36+).
 *
 * Defensive safeguards built from scratch:
 * - Calls [startForeground] with FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION (API 29+) BEFORE [MediaProjectionManager.getMediaProjection].
 * - Enforces single-use consent tokens via [ProjectionStateMachine] (Android 14+ compatibility).
 * - Registers [MediaProjection.Callback] BEFORE [MediaProjection.createVirtualDisplay] (Android 14+ requirement).
 * - Handles row stride padding cleanly to prevent bitmap corruption/OOM on high-DPI & foldable screens.
 * - Throttles capture rate (~1 frame / 1.5s) to protect battery & RAM and cleans up all resources on error or revocation.
 */
class FridayProjectionService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var lastFrameCapturedMs: Long = 0L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            logInfo("System or user revoked MediaProjection via Callback.onStop()")
            teardownResources("Screen sharing ended by Android system")
            stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                logInfo("Received ACTION_STOP")
                teardownResources("Screen sharing stopped by user")
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val consentData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_CONSENT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_CONSENT_DATA)
                }
                val tokenId = intent.getStringExtra(EXTRA_CONSENT_TOKEN_ID).orEmpty()

                if (resultCode != Activity.RESULT_OK || consentData == null) {
                    val msg = "Invalid MediaProjection consent result (resultCode=$resultCode, hasData=${consentData != null})."
                    logError(msg)
                    VisualContextRepository.stateMachine.onError(msg)
                    stopSelf()
                    return START_NOT_STICKY
                }

                startCaptureSafely(resultCode, consentData, tokenId)
                return START_NOT_STICKY
            }

            else -> {
                logWarn("Started with unknown or null action; stopping cleanly.")
                stopSelf()
                return START_NOT_STICKY
            }
        }
    }

    private fun startCaptureSafely(resultCode: Int, consentData: Intent, tokenId: String) {
        // Ensure any prior session is fully cleaned up first
        cleanupHardwareOnly()

        val transition = VisualContextRepository.stateMachine.tryStartWithConsent(tokenId)
        if (transition.isFailure) {
            logError(transition.exceptionOrNull()?.message ?: "Consent token rejected")
            stopSelf()
            return
        }

        try {
            // 1. MUST enter foreground BEFORE requesting MediaProjection on Android 10–17
            ensureNotificationChannel()
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            logInfo("Foreground service entered cleanly (SDK=${Build.VERSION.SDK_INT})")

            // 2. Obtain MediaProjection
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
                ?: throw IllegalStateException("MediaProjectionManager unavailable on this device.")

            val projection = mgr.getMediaProjection(resultCode, consentData)
                ?: throw IllegalStateException("Android returned null MediaProjection (consent may have expired).")
            mediaProjection = projection

            // 3. Prepare dedicated background HandlerThread
            val thread = HandlerThread("FridayScreenCapture").apply { start() }
            captureThread = thread
            val handler = Handler(thread.looper)
            captureHandler = handler

            // 4. Register MediaProjection.Callback BEFORE createVirtualDisplay (mandatory on Android 14+)
            projection.registerCallback(projectionCallback, handler)

            // 5. Compute safe scaled capture dimensions using display metrics
            val metrics = resources.displayMetrics
            val rawW = metrics.widthPixels.coerceAtLeast(360)
            val rawH = metrics.heightPixels.coerceAtLeast(640)
            val scale = minOf(1f, 720f / maxOf(rawW, rawH).toFloat())
            val width = ((rawW * scale).toInt() / 2) * 2
            val height = ((rawH * scale).toInt() / 2) * 2
            val densityDpi = metrics.densityDpi

            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            imageReader = reader

            reader.setOnImageAvailableListener({ r ->
                captureLatestFrameThrottled(r, width, height)
            }, handler)

            virtualDisplay = projection.createVirtualDisplay(
                "FRIDAY_Vision_Display",
                width,
                height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler,
            ) ?: throw IllegalStateException("createVirtualDisplay returned null.")

            VisualContextRepository.stateMachine.onForegroundAndProjectionActive(tokenId)
            logInfo("VirtualDisplay active at ${width}x${height} (${densityDpi}dpi)")
        } catch (t: Throwable) {
            val detail = "${t::class.simpleName}: ${t.message ?: "unknown MediaProjection error"}"
            logError("Screen capture startup failed: $detail")
            cleanupHardwareOnly()
            VisualContextRepository.stateMachine.onError(detail)
            stopForegroundCompat()
            stopSelf()
        }
    }

    private fun captureLatestFrameThrottled(reader: ImageReader, targetW: Int, targetH: Int) {
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        try {
            val now = System.currentTimeMillis()
            if (now - lastFrameCapturedMs < CAPTURE_INTERVAL_MS) {
                return
            }
            val plane = image.planes.firstOrNull() ?: return
            val buffer = plane.buffer ?: return
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * targetW
            val paddedWidth = targetW + (if (pixelStride > 0) rowPadding / pixelStride else 0)

            val fullBitmap = Bitmap.createBitmap(paddedWidth, targetH, Bitmap.Config.ARGB_8888)
            try {
                fullBitmap.copyPixelsFromBuffer(buffer)
                val cropped = if (paddedWidth != targetW) {
                    Bitmap.createBitmap(fullBitmap, 0, 0, targetW, targetH)
                } else {
                    fullBitmap
                }
                try {
                    VisualContextRepository.updateFromBitmap(
                        bitmap = cropped,
                        source = VisualSource.SCREEN_SHARE,
                        label = "Live Screen",
                    )
                    lastFrameCapturedMs = now
                } finally {
                    if (cropped !== fullBitmap) cropped.recycle()
                }
            } finally {
                fullBitmap.recycle()
            }
        } catch (t: Throwable) {
            logWarn("Frame conversion skipped: ${t.message}")
        } finally {
            runCatching { image.close() }
        }
    }

    override fun onDestroy() {
        teardownResources("Screen sharing service destroyed")
        super.onDestroy()
    }

    private fun teardownResources(reason: String) {
        VisualContextRepository.stateMachine.onStopping(reason)
        cleanupHardwareOnly()
        stopForegroundCompat()
        VisualContextRepository.stateMachine.onStopped(reason)
    }

    private fun cleanupHardwareOnly() {
        runCatching { imageReader?.setOnImageAvailableListener(null, null) }
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
        runCatching { captureThread?.quitSafely() }
        captureThread = null
        captureHandler = null
    }

    private fun stopForegroundCompat() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "FRIDAY Screen Vision",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Active while FRIDAY is capturing screen context with your consent."
                setShowBadge(false)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, FridayProjectionService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this,
            1001,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("FRIDAY Screen Vision Active")
            .setContentText("Sharing live screen snapshot in RAM only. Tap Stop anytime.")
            .setOngoing(true)
            .setSilent(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop Screen Share", stopPending)
            .build()
    }

    private fun logInfo(msg: String) = VisualContextRepository.diagnostics?.info("FridayProjectionService", msg)
    private fun logWarn(msg: String) = VisualContextRepository.diagnostics?.warn("FridayProjectionService", msg)
    private fun logError(msg: String) = VisualContextRepository.diagnostics?.error("FridayProjectionService", msg)

    companion object {
        const val ACTION_START = "com.friday.assistant.vision.ACTION_START"
        const val ACTION_STOP = "com.friday.assistant.vision.ACTION_STOP"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_CONSENT_DATA = "extra_consent_data"
        const val EXTRA_CONSENT_TOKEN_ID = "extra_consent_token_id"
        private const val CHANNEL_ID = "friday_vision_channel"
        private const val NOTIFICATION_ID = 4201
        private const val CAPTURE_INTERVAL_MS = 1500L

        fun buildStartIntent(context: Context, resultCode: Int, consentData: Intent): Intent =
            Intent(context, FridayProjectionService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_CONSENT_DATA, consentData)
                putExtra(EXTRA_CONSENT_TOKEN_ID, UUID.randomUUID().toString())
            }

        fun buildStopIntent(context: Context): Intent =
            Intent(context, FridayProjectionService::class.java).apply {
                action = ACTION_STOP
            }
    }
}
