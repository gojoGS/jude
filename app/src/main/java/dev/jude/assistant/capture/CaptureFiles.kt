package dev.jude.assistant.capture

import android.content.Context
import dev.jude.assistant.platform.ShareTarget
import java.io.File

/**
 * Cache locations for bytes Jude produced locally. The camera output lives in its own subdirectory
 * because it is the only one FileProvider exposes; screenshots and shared images are read by the
 * app itself and need no provider root.
 *
 * The cache is transient by design. [MainActivity] reads the file into the existing
 * Base64 attachment path immediately, so losing the cache copy later costs nothing.
 */
object CaptureFiles {

    private const val ROOT = "captures"
    private const val CAMERA = "camera"
    private const val SCREENSHOTS = "screenshots"
    private const val SHARED = "share"

    /** Must match the `<cache-path>` in `res/xml/file_paths.xml`. */
    fun cameraDir(context: Context): File = directory(context, CAMERA)

    fun screenshotDir(context: Context): File = directory(context, SCREENSHOTS)

    fun shareDir(context: Context): File = directory(context, SHARED)

    fun newCameraFile(context: Context, now: Long = System.currentTimeMillis()): File =
        File(cameraDir(context), CaptureNaming.photo(now))

    fun newScreenshotFile(context: Context, now: Long = System.currentTimeMillis()): File =
        File(screenshotDir(context), CaptureNaming.screenshot(now))

    fun newSharedFile(
        context: Context,
        now: Long,
        index: Int,
        mime: String?,
    ): File = File(
        shareDir(context),
        CaptureNaming.sharedImage(now, index, ShareTarget.extensionForMime(mime)),
    )

    private fun directory(context: Context, name: String): File =
        File(File(context.cacheDir, ROOT), name).apply { mkdirs() }
}
