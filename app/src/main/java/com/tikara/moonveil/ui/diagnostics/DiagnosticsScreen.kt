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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.R
import com.tikara.moonveil.core.diagnostics.DiagnosticsViewModel
import com.tikara.moonveil.core.diagnostics.DiagnosticsViewModelFactory

@Composable
fun DiagnosticsScreen(innerPadding: PaddingValues) {
    val context = LocalContext.current
    val viewModel: DiagnosticsViewModel = viewModel(factory = DiagnosticsViewModelFactory(context))
    val report by viewModel.report.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> uri?.let(viewModel::export) }
    Column(
        modifier = Modifier.fillMaxSize().padding(innerPadding).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.diagnostics_title), style = MaterialTheme.typography.headlineSmall)
        Button(onClick = viewModel::refresh, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.diagnostics_refresh))
        }
        Button(
            onClick = { exportLauncher.launch("moonveil-diagnostics.json") },
            modifier = Modifier.fillMaxWidth(),
            enabled = report != null,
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
