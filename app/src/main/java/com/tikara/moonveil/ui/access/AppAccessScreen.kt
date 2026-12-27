package com.tikara.moonveil.ui.access

import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.R
import com.tikara.moonveil.core.access.AccessMode
import com.tikara.moonveil.core.access.AppAccessStore
import com.tikara.moonveil.core.profile.moonveilDataStore
import com.tikara.moonveil.core.access.AppAccessViewModel

private data class InstalledApp(val label: String, val packageName: String)

@Composable
fun AppAccessScreen(innerPadding: PaddingValues) {
    val context = LocalContext.current
    val viewModel = viewModel { AppAccessViewModel(AppAccessStore(context.moonveilDataStore)) }
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    val apps by androidx.compose.runtime.produceState<List<InstalledApp>>(emptyList(), context) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            context.packageManager.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
                PackageManager.MATCH_ALL,
            )
                .map { it.activityInfo.applicationInfo }
                .distinctBy { it.packageName }
                .filter { it.packageName != context.packageName }
                .map { app ->
                    InstalledApp(
                        label = context.packageManager.getApplicationLabel(app).toString(),
                        packageName = app.packageName,
                    )
                }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
        }
    }
    val filteredApps = apps.filter {
        query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.settings_access_title),
            modifier = Modifier.padding(top = 16.dp),
            style = MaterialTheme.typography.headlineSmall,
        )
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AccessMode.entries.forEach { mode ->
                FilterChip(
                    selected = settings.mode == mode,
                    onClick = { viewModel.setMode(mode) },
                    label = { Text(stringResource(mode.labelRes())) },
                )
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.access_search)) },
            singleLine = true,
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(filteredApps, key = InstalledApp::packageName) { app ->
                ListItem(
                    supportingContent = { Text(app.packageName) },
                    trailingContent = {
                        Switch(
                            checked = app.packageName in settings.packages,
                            enabled = settings.mode != AccessMode.All,
                            onCheckedChange = { checked ->
                                val next = settings.packages.toMutableSet()
                                if (checked) next += app.packageName else next -= app.packageName
                                viewModel.setPackages(next)
                            },
                        )
                    },
                ) { Text(app.label) }
            }
        }
    }
}

private fun AccessMode.labelRes(): Int = when (this) {
    AccessMode.All -> R.string.access_mode_all
    AccessMode.AllowList -> R.string.access_mode_allow_list
    AccessMode.DenyList -> R.string.access_mode_deny_list
}
