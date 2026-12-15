package app.morningroutine.ui

import android.app.Activity
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Hides the status bar, the navigation bar and Samsung's taskbar (which is part of the
 * navigation bar on One UI tablets). A swipe from the edge shows them briefly.
 *
 * Android shows the bars again after a dialog, a permission screen, the lock screen or a
 * focus change, so call this from onResume and onWindowFocusChanged too, not only onCreate.
 */
fun Activity.hideSystemBars() {
    window.attributes = window.attributes.apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }
    WindowCompat.getInsetsController(window, window.decorView).apply {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsetsCompat.Type.systemBars())
    }
}
