package dev.jude.assistant

import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat

/**
 * Every product screen installs the persisted theme before inflation, then re-checks it on resume
 * so returning from Appearance repaints the screens already on the back stack.
 */
open class JudeActivity : AppCompatActivity() {

    private var appliedThemeId: String? = null

    protected val judePalette: JudePalette by lazy { JudePalette(this) }
    protected val judeType: JudeType by lazy { JudeType(this) }
    protected val judeSkin: JudeSkin by lazy { JudeSkin(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        val theme = ThemeStore.current(this)
        appliedThemeId = theme.id
        setTheme(theme.styleRes)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setBackgroundDrawable(ColorDrawable(judePalette.bg))
    }

    override fun onResume() {
        super.onResume()
        if (ThemeStore.current(this).id != appliedThemeId) recreate()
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
