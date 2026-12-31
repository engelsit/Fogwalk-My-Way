package app.fogwalk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import app.fogwalk.BuildConfig
import app.fogwalk.R
import app.fogwalk.ui.components.SectionTitle
import app.fogwalk.ui.components.UCard
import app.fogwalk.ui.theme.U
import app.fogwalk.ui.theme.UType
import app.fogwalk.update.ForkUpdater
import app.fogwalk.update.UpdateCatalog
import app.fogwalk.update.UpdateOffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun UpdateSection() {
    // Debug and demo apps must not download an update for the real installation.
    val context = LocalContext.current
    if (BuildConfig.DEBUG || BuildConfig.DEMO || context.packageName != "app.fogwalk.walkmode") return
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var task by remember { mutableStateOf("") }
    var state by remember { mutableStateOf<Int?>(null) }
    var offer by remember { mutableStateOf<UpdateOffer?>(null) }
    var ready by remember { mutableStateOf<File?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var bytes by remember { mutableLongStateOf(0L) }
    val busy = task.isNotEmpty()

    fun offerInstall() {
        val file = ready ?: return
        val update = offer ?: return
        if (task.isNotEmpty()) return
        job = scope.launch {
            task = "install"; state = null
            try {
                context.startActivity(ForkUpdater.installer(context, file, update))
                state = R.string.update_installer_open
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { state = R.string.update_failed }
            finally { task = ""; job = null }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (ForkUpdater.canInstall(context)) offerInstall() else state = R.string.update_permission
    }

    SectionTitle(stringResource(R.string.update_section))
    UCard {
        Text(stringResource(R.string.update_installed, BuildConfig.VERSION_NAME), style = UType.Strong)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(enabled = !busy, onClick = {
                job = scope.launch {
                    task = "check"; state = null; offer = null; ready = null
                    try {
                        val found = ForkUpdater.check()
                        if (UpdateCatalog.isNewer(found, BuildConfig.VERSION_CODE)) offer = found
                        else state = R.string.update_current
                    } catch (e: CancellationException) { state = R.string.update_cancelled; throw e }
                    catch (_: Exception) { state = R.string.update_failed }
                    finally { task = ""; job = null }
                }
            }) { Text(stringResource(R.string.update_check), color = U.c.accent, style = UType.Button) }
            if (task == "check" || task == "install") CircularProgressIndicator(
                modifier = Modifier.padding(4.dp), color = U.c.accent, strokeWidth = 2.dp)
        }
        val update = offer
        if (update != null) {
            Text(stringResource(R.string.update_available, update.name), style = UType.Strong.copy(color = U.c.accent))
            Text(android.text.format.Formatter.formatFileSize(context, update.size), style = UType.Small)
            if (update.changes.isNotEmpty()) Text(update.changes.joinToString("\n") { "• $it" }, style = UType.Sub)
            if (task == "download") {
                LinearProgressIndicator(progress = { (bytes.toDouble() / update.size).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(), color = U.c.accent)
                Text(stringResource(R.string.update_progress,
                    android.text.format.Formatter.formatFileSize(context, bytes),
                    android.text.format.Formatter.formatFileSize(context, update.size)), style = UType.Small)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (ready == null) {
                    TextButton(enabled = !busy, onClick = { confirm = true }) {
                        Text(stringResource(R.string.update_download), color = U.c.accent, style = UType.Button)
                    }
                } else {
                    TextButton(enabled = !busy, onClick = {
                        if (ForkUpdater.canInstall(context)) offerInstall()
                        else try { permission.launch(ForkUpdater.permissionIntent(context)) }
                        catch (_: Exception) { state = R.string.update_permission }
                    }) {
                        Text(stringResource(R.string.update_install), color = U.c.accent, style = UType.Button)
                    }
                }
            }
        }
        if (busy) TextButton(onClick = { job?.cancel() }) { Text(stringResource(R.string.cancel)) }
        state?.let { Text(stringResource(it), style = UType.Small) }
    }

    if (confirm && offer != null) {
        val selected = offer!!
        AlertDialog(onDismissRequest = { confirm = false }, containerColor = U.c.bg,
            title = { Text(stringResource(R.string.update_download_title, selected.name), style = UType.Strong) },
            text = { Text(stringResource(R.string.update_download_confirm,
                android.text.format.Formatter.formatFileSize(context, selected.size)), style = UType.Sub) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    if (!busy) job = scope.launch {
                        task = "download"; bytes = 0; state = null; ready = null
                        try {
                            ready = ForkUpdater.download(context, selected) { count, _ ->
                                withContext(Dispatchers.Main) { bytes = count }
                            }
                            state = R.string.update_verified
                        } catch (e: CancellationException) { state = R.string.update_cancelled; throw e }
                        catch (_: Exception) { state = R.string.update_failed }
                        finally { task = ""; job = null }
                    }
                }) { Text(stringResource(R.string.update_download), color = U.c.accent) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } })
    }
}
