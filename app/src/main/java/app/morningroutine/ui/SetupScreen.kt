package app.morningroutine.ui

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as SysSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.morningroutine.R
import app.morningroutine.alarm.Alarms
import app.morningroutine.data.Store
import kotlinx.coroutines.delay

/** First-run walkthrough: PIN, then every permission the morning alarm depends on. */
@Composable
fun SetupScreen(firstRun: Boolean, canFinish: () -> Boolean, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val settings by Store.get(ctx).settings.collectAsState()
    Column(
        Modifier.fillMaxSize().background(Color(0xFFF3EEE4)).safeDrawingPadding()
            .verticalScroll(rememberScrollState()).padding(24.dp),
    ) {
        Text(stringResource(R.string.setup_title), fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.setup_intro), color = Ink.copy(alpha = 0.7f))
        Spacer(Modifier.height(12.dp))
        SetupContent(firstRun)
        Spacer(Modifier.height(16.dp))
        if (settings.pin.length != 4) Text(stringResource(R.string.pin_required), color = Color(0xFFC62828))
        Button(enabled = settings.pin.length == 4 && canFinish(), onClick = onDone) { Text(stringResource(R.string.setup_done)) }
    }
}

@Composable
fun SetupContent(firstRun: Boolean) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    if (tick < 0) return // reading tick re-checks the permission states every second

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }

    if (firstRun) PinSetupCard()

    val notifOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    PermRow(stringResource(R.string.perm_notif), stringResource(R.string.perm_notif_hint), notifOk) {
        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    val exactOk = ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    PermRow(stringResource(R.string.perm_exact), stringResource(R.string.perm_exact_hint), exactOk) {
        open(ctx, Intent(SysSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + ctx.packageName)))
    }

    if (Build.VERSION.SDK_INT >= 34) {
        PermRow(stringResource(R.string.perm_fullscreen), stringResource(R.string.perm_fullscreen_hint), Alarms.canUseFullScreen(ctx)) {
            open(ctx, Intent(SysSettings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + ctx.packageName)))
        }
    }

    // Optional: the full-screen notification is the main path. Android blocks this permission for
    // sideloaded apps as a "restricted setting" until it is unlocked in App info.
    PermRow(
        stringResource(R.string.perm_overlay), stringResource(R.string.perm_overlay_hint),
        SysSettings.canDrawOverlays(ctx), optional = true,
        extra = {
            Text(stringResource(R.string.perm_restricted_hint), fontSize = 13.sp, color = Ink.copy(alpha = 0.7f))
            OutlinedButton(onClick = {
                open(ctx, Intent(SysSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)))
            }) { Text(stringResource(R.string.open_app_info)) }
        },
    ) {
        open(ctx, Intent(SysSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)))
    }

    val battOk = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    PermRow(stringResource(R.string.perm_battery), stringResource(R.string.perm_battery_hint), battOk) {
        @Suppress("BatteryLife")
        open(ctx, Intent(SysSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName)))
    }

    run {
        var samsungDone by remember { mutableStateOf(prefs(ctx).getBoolean("samsung_never_sleep", false)) }
        SectionCard("🔋  " + stringResource(R.string.perm_samsung)) {
            Text(stringResource(R.string.perm_samsung_hint), fontSize = 14.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = {
                    open(ctx, Intent(SysSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)))
                }) { Text(stringResource(R.string.open_settings)) }
                Spacer(Modifier.width(12.dp))
                Checkbox(samsungDone, { v -> samsungDone = v; prefs(ctx).edit().putBoolean("samsung_never_sleep", v).apply() })
                Text(stringResource(R.string.done_check))
            }
        }
    }

    TestCard()
}

/** Test the alarm and the routine. On the Preview tab, and linked from the permissions. */
@Composable
fun TestCard() {
    val ctx = LocalContext.current
    SectionCard("🔔  " + stringResource(R.string.test_alarm)) {
        Text(stringResource(R.string.test_alarm_hint), fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { Alarms.scheduleTest(ctx, 60) }) { Text(stringResource(R.string.test_in_1_min)) }
            OutlinedButton(onClick = {
                ctx.startActivity(Intent(ctx, app.morningroutine.RoutineActivity::class.java).putExtra("test", true))
            }) { Text(stringResource(R.string.test_now)) }
        }
        val next = Alarms.scheduleNext(ctx)
        Text(stringResource(R.string.next_alarm) + " " + (next?.toString()?.replace('T', ' ') ?: "–"), fontSize = 14.sp)
    }
}

private fun prefs(ctx: Context) = ctx.getSharedPreferences("setup", Context.MODE_PRIVATE)

private fun open(ctx: Context, intent: Intent) {
    runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure {
        runCatching {
            ctx.startActivity(
                Intent(SysSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

@Composable
private fun PermRow(
    title: String,
    hint: String,
    ok: Boolean,
    optional: Boolean = false,
    extra: @Composable () -> Unit = {},
    fix: () -> Unit,
) {
    val mark = when {
        ok -> "✅  "
        optional -> "➖  "
        else -> "⚠️  "
    }
    SectionCard(mark + title + if (optional && !ok) " · " + stringResource(R.string.optional) else "") {
        Text(hint, fontSize = 14.sp)
        if (!ok) {
            Button(onClick = fix) { Text(stringResource(R.string.allow)) }
            extra()
        }
    }
}

@Composable
private fun PinSetupCard() {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    var pin by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }
    SectionCard((if (saved) "✅  " else "🔒  ") + stringResource(R.string.pin_choose)) {
        Text(stringResource(R.string.pin_choose_hint), fontSize = 14.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.OutlinedTextField(
                pin, { v -> if (v.length <= 4 && v.all { it.isDigit() }) pin = v },
                singleLine = true, label = { Text("PIN") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            )
            Spacer(Modifier.width(12.dp))
            Button(enabled = pin.length == 4, onClick = { store.update { it.copy(pin = pin) }; saved = true }) {
                Text(stringResource(R.string.save))
            }
        }
    }
}
