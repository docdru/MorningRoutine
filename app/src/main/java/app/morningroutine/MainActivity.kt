package app.morningroutine

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.morningroutine.alarm.Alarms
import app.morningroutine.data.Planner
import app.morningroutine.data.Store
import app.morningroutine.ui.AppTheme
import app.morningroutine.ui.Gear
import app.morningroutine.ui.Ink
import app.morningroutine.ui.SettingsScreen
import app.morningroutine.ui.SetupScreen
import app.morningroutine.ui.hideSystemBars
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

enum class Screen { HOME, PIN, SETTINGS, SETUP }

class MainActivity : ComponentActivity() {

    private var screen by mutableStateOf(Screen.HOME)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hideSystemBars()
        val store = Store.get(this)
        if (!store.settings.value.setupDone) screen = Screen.SETUP
        else if (intent.getBooleanExtra(EXTRA_PIN, false)) screen = Screen.PIN
        else if (savedInstanceState != null && savedInstanceState.getString(KEY_SCREEN) == Screen.SETTINGS.name &&
            SystemClock.elapsedRealtime() - savedInstanceState.getLong(KEY_SAVED_AT) in 0..SETTINGS_RESTORE_MS
        ) {
            // Android may recreate the activity while a system screen (the file picker for the
            // holiday import) is in front. Come back to Settings instead of the night screen, so
            // the picked file still arrives, but only shortly after: a later restore asks for the PIN.
            screen = Screen.SETTINGS
        }
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { ServerSync.get(this@MainActivity).follow() } }
        setContent {
            AppTheme {
                BackHandler(enabled = screen != Screen.HOME && store.settings.value.setupDone) { screen = Screen.HOME }
                when (screen) {
                    Screen.HOME -> HomeScreen(onSettings = { screen = Screen.PIN })
                    Screen.PIN -> PinScreen(
                        check = { it == store.settings.value.pin },
                        onOk = { screen = Screen.SETTINGS },
                        onCancel = { screen = Screen.HOME },
                    )
                    Screen.SETTINGS -> SettingsScreen(onClose = { screen = Screen.HOME })
                    Screen.SETUP -> SetupScreen(firstRun = !store.settings.value.setupDone, canFinish = { store.settings.value.pin.length == 4 }, onDone = {
                        store.update { it.copy(setupDone = true) }
                        screen = Screen.SETTINGS
                    })
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SCREEN, screen.name)
        outState.putLong(KEY_SAVED_AT, SystemClock.elapsedRealtime())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_PIN, false) && Store.get(this).settings.value.setupDone) screen = Screen.PIN
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        Alarms.scheduleNext(this)
        // If a routine is running right now (e.g. the tablet was unlocked by hand), show it.
        val s = Store.get(this).settings.value
        if (screen == Screen.HOME && s.setupDone && !RoutineControl.stoppedToday(this) &&
            Planner.current(LocalDateTime.now(), s) != null
        ) {
            startActivity(Intent(this, RoutineActivity::class.java))
        }
    }

    companion object {
        const val EXTRA_PIN = "pin"
        private const val KEY_SCREEN = "screen"
        private const val KEY_SAVED_AT = "savedAt"
        private const val SETTINGS_RESTORE_MS = 10 * 60 * 1000L
    }
}

/** Calm night screen: when the next morning starts, and the stars so far. */
@Composable
fun HomeScreen(onSettings: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val store = remember { Store.get(ctx) }
    val settings by store.settings.collectAsState()
    val rewards by store.rewards.collectAsState()
    val link by remember { ServerSync.get(ctx).link }.collectAsState()
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) { delay(30_000); now = LocalDateTime.now() }
    }
    val next = Planner.nextWake(now, settings)
    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF16203F), Color(0xFF2C3566)))),
    ) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("🌙", fontSize = 110.sp)
            Spacer(Modifier.height(12.dp))
            if (next != null) {
                val day = next.wake.format(DateTimeFormatter.ofPattern("EEEE"))
                val time = next.wake.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("☀️", fontSize = 56.sp)
                    Text("  $time", fontSize = 64.sp, color = Color.White, fontWeight = FontWeight.Bold)
                }
                Text(day, fontSize = 22.sp, color = Color.White.copy(alpha = 0.6f))
            }
            Spacer(Modifier.height(28.dp))
            val goal = settings.starGoal.coerceAtLeast(1)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                repeat(goal) { i -> Text(if (i < rewards.stars % goal) "⭐" else "☆", fontSize = 36.sp, color = Color.White.copy(alpha = 0.5f)) }
                Text("  → ${settings.treatIcon}", fontSize = 36.sp)
            }
        }
        Gear(Modifier.align(Alignment.TopEnd), dark = true, onLongPress = onSettings)
        // A permission the alarm needs was taken away, or changes from the server don't arrive:
        // show a warning for the parents.
        if (!Alarms.ready(ctx) || ServerSync.isStale(link)) {
            Text("⚠️", fontSize = 40.sp, modifier = Modifier.align(Alignment.TopStart).padding(16.dp))
        }
    }
}

@Composable
fun PinScreen(check: (String) -> Boolean, onOk: () -> Unit, onCancel: () -> Unit, title: String? = null) {
    var entered by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().background(Color(0xFFF3EEE4)).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title ?: androidx.compose.ui.res.stringResource(R.string.pin_title), fontSize = 22.sp, color = Ink)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            repeat(4) { i ->
                Box(
                    Modifier.size(22.dp).clip(CircleShape)
                        .background(if (i < entered.length) Ink else Color.White)
                )
            }
        }
        if (wrong) Text(androidx.compose.ui.res.stringResource(R.string.pin_wrong), color = Color(0xFFC62828))
        Spacer(Modifier.height(16.dp))
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "✕", "0", "⌫")
        keys.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { k ->
                    Box(
                        Modifier.padding(6.dp).size(76.dp).clip(CircleShape).background(Color.White).clickable {
                            when (k) {
                                "✕" -> onCancel()
                                "⌫" -> entered = entered.dropLast(1)
                                else -> if (entered.length < 4) {
                                    entered += k
                                    if (entered.length == 4) {
                                        if (check(entered)) onOk() else { wrong = true; entered = "" }
                                    }
                                }
                            }
                        },
                        contentAlignment = Alignment.Center,
                    ) { Text(k, fontSize = 30.sp, color = Ink) }
                }
            }
        }
    }
}
