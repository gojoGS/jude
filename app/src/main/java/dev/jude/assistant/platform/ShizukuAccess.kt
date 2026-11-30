package dev.jude.assistant.platform

import android.content.Context
import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

/**
 * Optional Shizuku bridge for grants the system does not offer as runtime dialogs, notably
 * `READ_SMS`. Shizuku runs with shell identity over wireless debugging, so `pm grant` works the
 * same as over adb but without a computer. Never required: without Shizuku the app keeps falling
 * back to notification-captured texts.
 */
object ShizukuAccess {

    const val REQUEST_CODE = 7021

    private const val PACKAGE = "moe.shizuku.privileged.api"

    fun installed(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(PACKAGE, 0)
        true
    }.getOrDefault(false)

    fun running(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun authorized(): Boolean = running() &&
        !Shizuku.isPreV11() &&
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

    fun requestPermission() {
        Shizuku.requestPermission(REQUEST_CODE)
    }

    /**
     * Runs `pm grant <package> READ_SMS` through Shizuku. Returns null on success, else a short
     * error. The process helper is private in the Shizuku API, so it is invoked reflectively; any
     * failure leaves the permission ungranted and the app on the notification fallback.
     */
    fun grantReadSms(packageName: String): String? = try {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        )
        method.isAccessible = true
        val process = method.invoke(null, arrayOf("sh", "-c", command(packageName)), null, null) as Process
        val code = process.waitFor()
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        if (code == 0) null else output.ifEmpty { "pm grant exited with $code" }
    } catch (
        // Reflection, the shell process, and the grant all fail through this one message.
        @Suppress("TooGenericExceptionCaught") expected: Exception,
    ) {
        expected.message ?: expected.javaClass.simpleName
    }

    fun command(packageName: String): String =
        "pm grant $packageName android.permission.READ_SMS"

    fun adbCommand(packageName: String): String = "adb shell ${command(packageName)}"
}
