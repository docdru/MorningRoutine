package app.morningroutine.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.morningroutine.R
import app.morningroutine.RoutineControl
import app.morningroutine.update.Updater
import kotlinx.coroutines.launch

/** On top of every settings tab, only while a newer release is waiting or being installed. */
@Composable
fun UpdateBanner() {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { Updater.checkIfDue(ctx.applicationContext) }
    val state by Updater.state.collectAsState()
    when (state) {
        is Updater.State.Available, is Updater.State.Downloading,
        is Updater.State.Installing, is Updater.State.NeedsPermission -> UpdateCard(showVersion = false)
        else -> {}
    }
}

@Composable
fun UpdateTab() {
    UpdateCard(showVersion = true)
}

@Composable
private fun UpdateCard(showVersion: Boolean) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val scope = rememberCoroutineScope()
    val state by Updater.state.collectAsState()
    val installed = remember { Updater.installedVersionName(app) }
    val routineOn = RoutineControl.isRunning

    SectionCard(stringResource(R.string.update_title)) {
        if (showVersion) Text(stringResource(R.string.update_installed, installed))
        when (val st = state) {
            Updater.State.Idle -> Hint(stringResource(R.string.update_hint))
            Updater.State.Checking -> Text(stringResource(R.string.update_checking))
            Updater.State.UpToDate -> Text(stringResource(R.string.update_up_to_date))
            is Updater.State.Available -> {
                Text(stringResource(R.string.update_available, st.release.versionName), fontWeight = FontWeight.SemiBold)
                if (st.release.notes.isNotBlank()) Hint(st.release.notes.take(600))
                if (routineOn) Hint(stringResource(R.string.update_routine_running))
                Button(enabled = !routineOn, onClick = { scope.launch { Updater.install(app, st.release) } }) {
                    Text(stringResource(R.string.update_install))
                }
            }
            is Updater.State.Downloading -> {
                Text(stringResource(R.string.update_downloading, st.release.versionName))
                LinearProgressIndicator(progress = { st.percent / 100f }, modifier = Modifier.fillMaxWidth())
            }
            is Updater.State.Installing -> Hint(stringResource(R.string.update_confirm_hint))
            is Updater.State.NeedsPermission -> {
                Hint(stringResource(R.string.update_permission_hint))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { runCatching { ctx.startActivity(Updater.unknownAppsSettings(ctx)) } }) {
                        Text(stringResource(R.string.update_allow))
                    }
                    Button(onClick = { scope.launch { Updater.install(app, st.release) } }) {
                        Text(stringResource(R.string.update_install))
                    }
                }
            }
            is Updater.State.Failed -> {
                Text(stringResource(R.string.update_failed, st.message))
                st.release?.let { r ->
                    Button(enabled = !routineOn, onClick = { scope.launch { Updater.install(app, r) } }) {
                        Text(stringResource(R.string.update_retry))
                    }
                }
            }
        }
        if (showVersion) {
            val busy = state is Updater.State.Checking || state is Updater.State.Downloading || state is Updater.State.Installing
            OutlinedButton(enabled = !busy, onClick = { scope.launch { Updater.check(app) } }) {
                Text(stringResource(R.string.update_check_now))
            }
        }
    }
}
