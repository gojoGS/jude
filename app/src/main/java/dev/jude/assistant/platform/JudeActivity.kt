package dev.jude.assistant.platform

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.WindowCompat
import dev.jude.assistant.automation.AutomationWatcher
import dev.jude.assistant.theme.JudePalette
import dev.jude.assistant.theme.JudeSkin
import dev.jude.assistant.theme.JudeTheme
import dev.jude.assistant.theme.JudeType
import dev.jude.assistant.theme.ThemeStore

/**
 * Every product screen installs the persisted theme before inflation, then re-checks it on resume
 * so returning from Appearance repaints the screens already on the back stack.
 */
open class JudeActivity : AppCompatActivity() {

    /**
     * The theme this instance applied in [onCreate]. Screens read this instead of the store, so a
     * row that reports the theme describes the resources actually installed in this activity.
     */
    protected var appliedTheme: JudeTheme = JudeTheme.defaultValue
        private set

    private var appliedDark: Boolean = false

    protected val judePalette: JudePalette by lazy { JudePalette(this) }
    protected val judeType: JudeType by lazy { JudeType(this) }
    protected val judeSkin: JudeSkin by lazy { JudeSkin(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        val theme = ThemeStore.current(this)
        val dark = ThemeStore.isDark(this)
        appliedTheme = theme
        appliedDark = dark
        setTheme(theme.styleRes(dark))
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setBackgroundDrawable(judePalette.background.toDrawable())
    }

    override fun onResume() {
        super.onResume()
        if (ThemeStore.current(this).id != appliedTheme.id ||
            ThemeStore.isDark(this) != appliedDark
        ) {
            recreate()
        }
        // A reboot, an app update, or an OEM cleaner can drop the charging/Wi-Fi watcher without the
        // user touching an automation. Any screen the user opens puts it back, so a paused or
        // force-stopped process does not leave event triggers silently dead until the next edit.
        if (AutomationWatcher.needed(this)) AutomationWatcher.start(this)
    }

    override fun setContentView(view: View?) {
        super.setContentView(view)
        view?.let { judeSkin.applyScreen(this, it) }
    }

    override fun setContentView(layoutResID: Int) {
        super.setContentView(layoutResID)
        judeSkin.applyScreen(this, findViewById(android.R.id.content))
    }
}
