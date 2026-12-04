package dev.jude.assistant.capture

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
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
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.ResultReceiver
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import dev.jude.assistant.R
import java.io.File

/**
 * Hosts the one-shot MediaProjection capture. Android 14+ requires a running foreground service of
 * type `mediaProjection` before [MediaProjectionManager.getMediaProjection], so this service starts
 * its notification first, captures exactly one frame, releases the projection, and stops.
 *
 * The consent result arrives from [ScreenCaptureActivity] through a [ResultReceiver]; denial and
 * cancellation never reach the service. A failure is reported with a human-readable reason because
 * the tool call has already returned by the time the person answers the system dialog.
 */
class ScreenCaptureService : Service() {

    private val worker = HandlerThread("jude-screen-capture").apply { start() }
    private val handler = Handler(worker.looper)

    @Volatile
    private var capturing = false

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var projectionCallback: MediaProjection.Callback? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_CAPTURE) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
        )
        if (capturing) return START_NOT_STICKY
        capturing = true

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val data = intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        val receiver = intent.getParcelableExtra(EXTRA_RECEIVER, ResultReceiver::class.java)
        if (resultCode != Activity.RESULT_OK || data == null) {
            finish(receiver, null, "Screen capture was cancelled. Nothing was attached.")
            return START_NOT_STICKY
        }

        handler.post { capture(resultCode, data, receiver) }
        return START_NOT_STICKY
    }

    private fun capture(resultCode: Int, data: Intent, receiver: ResultReceiver?) {
        val imageReader = startSession(resultCode, data, receiver) ?: return

        // Give the mirror one or two frames to settle so the first frame is not stale.
        val image = awaitFrame(imageReader, FRAME_TIMEOUT_MS)
        if (image == null) {
            finish(receiver, null, "No screen frame arrived. Another app may be recording the screen.")
            return
        }

        var target: File? = null
        @Suppress("TooGenericExceptionCaught") // Any failure must still release the frame and finish.
        val saved: File = try {
            val bitmap = image.toBitmap()
            if (bitmap == null) {
                finish(receiver, null, "Could not read the captured frame.")
                return
            }
            target = CaptureFiles.newScreenshotFile(this)
            target.outputStream().use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    error("PNG encoding failed")
                }
            }
            bitmap.recycle()
            target
        } catch (e: Throwable) {
            Log.w(TAG, "Screenshot write failed", e)
            target?.delete()
            finish(receiver, null, "Could not save the screenshot: ${e.message}")
            return
        } finally {
            image.close()
        }

        if (!AttachmentLimits.withinCap(saved.length())) {
            saved.delete()
            finish(receiver, null, AttachmentLimits.TOO_LARGE_MESSAGE)
            return
        }
        // Kept for the case where the consent activity is recreated before it can deliver the
        // result; a resumed conversation claims it exactly once.
        CaptureStaging.putPending(CaptureStaging.read(text = null, imagePaths = listOf(saved.path)))
        finish(receiver, saved, null)
    }

    /** Opens the projection and its virtual display; null when an error was already reported. */
    private fun startSession(
        resultCode: Int,
        data: Intent,
        receiver: ResultReceiver?,
    ): ImageReader? {
        val manager = getSystemService(MediaProjectionManager::class.java)
        if (manager == null) {
            finish(receiver, null, "Screen capture is not available on this phone.")
            return null
        }

        val created = runCatching { manager.getMediaProjection(resultCode, data) }
            .onFailure { Log.w(TAG, "MediaProjection refused", it) }
            .getOrNull()
        if (created == null) {
            finish(receiver, null, "Another app may be recording the screen. Nothing was attached.")
            return null
        }
        projection = created

        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                // The user revoked capture, or the system closed it. No frame is trustworthy now.
                Log.i(TAG, "MediaProjection stopped")
            }
        }
        projectionCallback = callback
        created.registerCallback(callback, handler)

        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        if (width <= 0 || height <= 0) {
            finish(receiver, null, "Could not measure the screen for a screenshot.")
            return null
        }

        val imageReader = runCatching {
            ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        }.onFailure {
            Log.w(TAG, "ImageReader failed", it)
            finish(receiver, null, "Could not start screen capture: ${it.message}")
            return null
        }.getOrNull() ?: return null
        reader = imageReader

        val display = runCatching {
            created.createVirtualDisplay(
                "jude-screenshot",
                width,
                height,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.surface,
                null,
                handler,
            )
        }.onFailure {
            Log.w(TAG, "VirtualDisplay failed", it)
            finish(receiver, null, "Could not start screen capture: ${it.message}")
            return null
        }.getOrNull() ?: return null
        virtualDisplay = display
        // Give the mirror one or two frames to settle so the first frame is not stale.
        SystemClock.sleep(180)
        return imageReader
    }

    private fun awaitFrame(imageReader: ImageReader, timeoutMs: Long): Image? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            val image = try {
                imageReader.acquireLatestImage()
            } catch (_: IllegalStateException) {
                null
            }
            if (image != null) return image
            SystemClock.sleep(50)
        }
        return null
    }

    private fun Image.toBitmap(): Bitmap? {
        val plane = planes.firstOrNull() ?: return null
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        if (pixelStride <= 0 || rowStride <= 0) return null
        val rowPadding = rowStride - pixelStride * width
        val paddedWidth = width + rowPadding / pixelStride
        val padded = createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        val buffer = plane.buffer
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)
        if (paddedWidth == width) return padded
        val cropped = Bitmap.createBitmap(padded, 0, 0, width, height)
        padded.recycle()
        return cropped
    }

    private fun finish(receiver: ResultReceiver?, file: File?, error: String?) {
        releaseCapture()
        val data = Bundle().apply {
            if (file != null) putString(KEY_PATH, file.path)
            if (error != null) putString(KEY_ERROR, error)
        }
        runCatching {
            receiver?.send(if (file != null) Activity.RESULT_OK else Activity.RESULT_CANCELED, data)
        }.onFailure { Log.w(TAG, "Could not deliver capture result", it) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    @Synchronized
    private fun releaseCapture() {
        virtualDisplay?.release()
        virtualDisplay = null
        reader?.close()
        reader = null
        projectionCallback?.let { callback ->
            runCatching { projection?.unregisterCallback(callback) }
        }
        projectionCallback = null
        runCatching { projection?.stop() }
        projection = null
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        releaseCapture()
        worker.quitSafely()
        super.onDestroy()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Screen capture",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Visible while Jude takes a single screenshot"
                setShowBadge(false)
            },
        )
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Jude")
            .setContentText("Taking a screenshot")
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    companion object {
        private const val TAG = "JudeScreenCapture"
        private const val CHANNEL_ID = "jude_screen_capture"
        private const val NOTIFICATION_ID = 42
        private const val FRAME_TIMEOUT_MS = 5_000L

        const val ACTION_CAPTURE = "dev.jude.assistant.action.CAPTURE_SCREEN"
        const val EXTRA_RESULT_CODE = "screen_result_code"
        const val EXTRA_RESULT_DATA = "screen_result_data"
        const val EXTRA_RECEIVER = "screen_result_receiver"
        const val KEY_PATH = "screen_path"
        const val KEY_ERROR = "screen_error"

        fun start(
            context: Context,
            resultCode: Int,
            data: Intent,
            receiver: ResultReceiver,
        ) {
            val intent = Intent(context, ScreenCaptureService::class.java)
                .setAction(ACTION_CAPTURE)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
                .putExtra(EXTRA_RECEIVER, receiver)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
