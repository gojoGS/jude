package dev.jude.assistant.capture

import android.content.ActivityNotFoundException
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import dev.jude.assistant.R
import dev.jude.assistant.conversation.ConversationLaunch
import java.io.File

/**
 * Invisible launcher for the system camera. The agent's `phone_take_photo` tool starts this
 * activity and returns at once; the person takes the photo, and the result is staged in
 * [MainActivity] as an unsent attachment. Nothing here blocks on the human.
 */
class PhotoCaptureActivity : AppCompatActivity() {

    private var photoPath: String? = null

    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val file = photoPath?.let { File(it) }
        if (!saved || file == null || !file.isFile) {
            file?.delete()
            Toast.makeText(this, getString(R.string.photo_capture_cancelled), Toast.LENGTH_SHORT).show()
            finish()
            return@registerForActivityResult
        }
        if (!AttachmentLimits.withinCap(file.length())) {
            file.delete()
            Toast.makeText(this, AttachmentLimits.TOO_LARGE_MESSAGE, Toast.LENGTH_LONG).show()
            finish()
            return@registerForActivityResult
        }
        // The camera owns the screen while the photo is taken, so the host can be recreated
        // before it reads the launch intent; the block keeps the path until the composer claims it.
        CaptureStaging.putPending(CaptureStaging.read(text = null, imagePaths = listOf(file.path)))
        ConversationLaunch.start(this, stagedImages = listOf(file.path))
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A rotation would otherwise relaunch the camera and lose the pending result.
        photoPath = savedInstanceState?.getString(KEY_PATH)
        if (savedInstanceState != null) {
            if (photoPath == null) finish()
            return
        }

        val file = CaptureFiles.newCameraFile(this)
        val uri = try {
            FileProvider.getUriForFile(this, "$packageName.files", file)
        } catch (e: IllegalArgumentException) {
            file.delete()
            Toast.makeText(this, getString(R.string.photo_capture_output_invalid, e.message), Toast.LENGTH_LONG).show()
            finish()
            return
        }
        photoPath = file.path
        try {
            camera.launch(uri)
        } catch (_: ActivityNotFoundException) {
            file.delete()
            photoPath = null
            Toast.makeText(this, getString(R.string.photo_capture_no_camera), Toast.LENGTH_LONG).show()
            finish()
        } catch (
            // The camera intent can fail in vendor-specific ways after the target is created.
            @Suppress("TooGenericExceptionCaught") expected: Exception,
        ) {
            file.delete()
            photoPath = null
            Toast.makeText(this, getString(R.string.photo_capture_failed, expected.message), Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PATH, photoPath)
    }

    companion object {
        private const val KEY_PATH = "photo_path"
    }
}
