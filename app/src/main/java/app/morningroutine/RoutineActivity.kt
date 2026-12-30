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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.morningroutine.alarm.Alarms
import app.morningroutine.ui.AppTheme
import app.morningroutine.ui.KidActions
import app.morningroutine.ui.KidScreen
import app.morningroutine.ui.hideSystemBars
import kotlinx.coroutines.launch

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
        hideSystemBars()
        Alarms.clearNotification(this)
        isTest = intent.getBooleanExtra("test", false)
        engine = RoutineEngine(this, lifecycleScope, demo = isTest)
        RoutineControl.attach(this)
        engine.onFinished = { finish() }
        engine.start()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                val server = ServerSync.get(this@RoutineActivity)
                launch { server.follow() }
                try {
                    server.morning.collect { engine.sharedMorning(it) }
                } finally {
                    engine.sharedMorning(null) // not listening any more
                }
            }
        }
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

    override fun onResume() {
        super.onResume()
        hideSystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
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
    override fun setSpeed(x: Int) = engine.setSpeed(x)
    override fun skipAhead() = engine.skipAhead()

    /** Ends the routine now: no star, volume restored, screen closed. */
    fun stopRoutine() = engine.end()
    override fun openSettings() {
        startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_PIN, true))
    }
}
