package app.morningroutine.ui

import android.text.format.DateUtils
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import app.morningroutine.R
import app.morningroutine.ServerLink
import app.morningroutine.ServerSync
import app.morningroutine.data.ServerException
import app.morningroutine.data.ServerException.Reason
import kotlinx.coroutines.launch

private val ErrorColor = Color(0xFFC62828)

/** Connects this tablet to the server, or shows how the connection does. */
@Composable
fun ServerTab(link: ServerLink?) {
    if (link == null) ConnectCard() else ConnectedCard(link)
}

@Composable
private fun ConnectCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var address by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Reason?>(null) }
    SectionCard(stringResource(R.string.server_title)) {
        Hint(stringResource(R.string.server_hint))
        Text(stringResource(R.string.server_how), color = Ink)
        OutlinedTextField(
            address, { address = it; error = null }, label = { Text(stringResource(R.string.server_address)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, KeyboardType.Uri),
        )
        OutlinedTextField(
            code, { v -> code = v.filter { it in '0'..'9' }.take(6); error = null },
            label = { Text(stringResource(R.string.server_code)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        error?.let { Text(reasonText(it), color = ErrorColor) }
        Hint(stringResource(R.string.server_replaces))
        Button(enabled = !busy && address.isNotBlank() && code.length == 6, onClick = {
            busy = true
            error = null
            scope.launch {
                try {
                    ServerSync.get(ctx).connect(address, code)
                } catch (e: ServerException) {
                    error = e.reason
                }
                busy = false
            }
        }) { Text(stringResource(if (busy) R.string.server_connecting else R.string.server_connect)) }
    }
}

@Composable
private fun ConnectedCard(link: ServerLink) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    SectionCard(stringResource(R.string.server_connected, link.child)) {
        Text(link.address, color = Ink)
        Hint(stringResource(R.string.server_connected_hint))
        Text(stringResource(R.string.server_last_contact, DateUtils.getRelativeTimeSpanString(link.lastContact).toString()), color = Ink)
        link.problem?.let { Text(reasonText(it), color = ErrorColor) }
        OutlinedButton(enabled = !busy, onClick = {
            busy = true
            scope.launch { ServerSync.get(ctx).disconnect() }
        }) { Text(stringResource(R.string.server_disconnect)) }
        Hint(stringResource(R.string.server_disconnect_hint))
    }
}

@Composable
private fun reasonText(reason: Reason): String = stringResource(
    when (reason) {
        Reason.BAD_ADDRESS -> R.string.server_bad_address
        Reason.OFFLINE -> R.string.server_offline
        Reason.NOT_THE_SERVER -> R.string.server_not_there
        Reason.WRONG_CODE -> R.string.server_wrong_code
        Reason.TOO_MANY_TRIES -> R.string.server_too_many_tries
        Reason.REMOVED -> R.string.server_removed
        Reason.TOO_MANY_STEPS -> R.string.server_too_many_steps
        Reason.TOO_MANY_QUESTIONS -> R.string.server_too_many_questions
        Reason.FAILED -> R.string.server_failed
    },
)
