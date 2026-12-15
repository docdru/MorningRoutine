package app.morningroutine

import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import app.morningroutine.alarm.Alarms
import app.morningroutine.ui.AppTheme
import app.morningroutine.ui.KidActions
import app.morningroutine.ui.KidScreen

/** The routine itself: shown over the lock screen, screen kept on, system bars hidden. */
class RoutineActivity : ComponentActivity(), KidActions {

    private lateinit var engine: RoutineEngine
    var isTest = false
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Volume keys act on the alarm stream the routine plays on.
        volumeControlStream = AudioManager.STREAM_ALARM
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        Alarms.clearNotification(this)
        isTest = intent.getBooleanExtra("test", false)
        engine = RoutineEngine(this, lifecycleScope, demo = isTest)
        RoutineControl.attach(this)
        engine.onFinished = { finish() }
        engine.start()
        // The kid shouldn't leave the routine by accident. Parents use the gear (long-press).
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {}
        })
        setContent {
            AppTheme {
                val ui by engine.ui.collectAsState()
                KidScreen(ui, this)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Alarms.clearNotification(this)
    }

    override fun onDestroy() {
        RoutineControl.detach(this)
        engine.release()
        super.onDestroy()
    }

    override fun done(stepId: String) = engine.markDone(stepId)
    override fun notYet(stepId: String) = engine.notYet(stepId)
    override fun out() = engine.finish()
    override fun skipWake() = engine.skipWakeScene()
    override fun stop() = RoutineControl.stop(this)

    /** Ends the routine now: no star, volume restored, screen closed. */
    fun stopRoutine() = engine.end()
    override fun openSettings() {
        startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_PIN, true))
    }
}
