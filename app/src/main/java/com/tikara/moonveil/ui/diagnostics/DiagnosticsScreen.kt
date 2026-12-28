package com.tikara.moonveil.ui.diagnostics

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.foundation.text.selection.SelectionContainer
import android.app.ApplicationExitInfo
import android.content.Intent
import androidx.core.net.toUri
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.ui.settings.PROJECT
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.R
import com.tikara.moonveil.core.diagnostics.DiagnosticsViewModel
import com.tikara.moonveil.core.diagnostics.DiagnosticsRepository
import com.tikara.moonveil.core.diagnostics.StartupHealth

@Composable
internal fun StartupNotice(health: StartupHealth, onContinue: (Boolean) -> Unit) {
    if (!health.hasIssue) return
    val context = LocalContext.current
    val logs = remember(health) {
        RuntimeLog.entries.value.filter { it.timestamp <= (health.crashTime ?: Long.MAX_VALUE) }.takeLast(100)
    }
    var showLogs by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeContentPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (health.missing.isNotEmpty()) {
                Text(stringResource(R.string.incomplete_apk), style = MaterialTheme.typography.headlineSmall)
                Text(health.missing.joinToString())
                Text(stringResource(R.string.install_abi, android.os.Build.SUPPORTED_ABIS.joinToString()))
                Button(onClick = {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, "$PROJECT/actions/workflows/android.yml".toUri()))
                    } catch (_: android.content.ActivityNotFoundException) {
                        android.widget.Toast.makeText(context, R.string.help_no_browser, android.widget.Toast.LENGTH_LONG).show()
                    }
                }) { Text(stringResource(R.string.install_builds)) }
            }
            health.crashTime?.let { time ->
                Text(stringResource(R.string.previous_crash), style = MaterialTheme.typography.headlineSmall)
                val reason = when (health.reason) {
                    ApplicationExitInfo.REASON_ANR -> R.string.exit_anr
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> R.string.exit_native
                    else -> R.string.exit_crash
                }
                Text(stringResource(reason))
                Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(time)))
            }
            Button(onClick = { onContinue(true) }) { Text(stringResource(R.string.diagnostics_title)) }
            TextButton(onClick = { onContinue(false) }) { Text(stringResource(R.string.continue_to_app)) }
            if (logs.isNotEmpty()) {
                TextButton(onClick = { showLogs = !showLogs }) { Text(stringResource(R.string.logs_title)) }
                if (showLogs) SelectionContainer {
                    Text(logs.joinToString("\n") { "[${it.level}] ${RuntimeLog.redact(it.message)}" },
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
fun DiagnosticsScreen(innerPadding: PaddingValues) {
    val context = LocalContext.current
    val viewModel = viewModel { DiagnosticsViewModel(DiagnosticsRepository(context)) }
    val report by viewModel.report.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> uri?.let(viewModel::export) }
    Column(
        modifier = Modifier.fillMaxSize().padding(innerPadding).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.diagnostics_title), style = MaterialTheme.typography.headlineSmall)
        Button(onClick = viewModel::refresh, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp)) else Text(stringResource(R.string.diagnostics_refresh))
        }
        Button(
            onClick = { exportLauncher.launch("moonveil-diagnostics.json") },
            modifier = Modifier.fillMaxWidth(),
            enabled = report != null && !busy,
        ) { Text(stringResource(R.string.diagnostics_export)) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        report?.let { value ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    value,
                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
