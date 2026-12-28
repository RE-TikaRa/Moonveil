package com.tikara.moonveil.ui.runtime

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigRepository
import com.tikara.moonveil.core.config.ConfigValidator
import com.tikara.moonveil.core.config.RouteCondition
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.pipeline.ConfigGenerationPipeline
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.runtime.RuntimeUpdate
import com.tikara.moonveil.ui.config.RuleEditor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.R
import com.tikara.moonveil.core.profile.moonveilDataStore
import com.tikara.moonveil.core.runtime.CoreSessionStore
import com.tikara.moonveil.core.clash.RuntimePage
import com.tikara.moonveil.core.clash.MihomoRuntimeViewModel
import com.tikara.moonveil.core.model.ConnectionInfo
import com.tikara.moonveil.core.model.LogEntry
import com.tikara.moonveil.core.model.RuleInfo

@Composable
internal fun runtimeViewModel(): MihomoRuntimeViewModel {
    val app = LocalContext.current.applicationContext
    return viewModel { MihomoRuntimeViewModel(java.io.File(app.applicationInfo.nativeLibraryDir), CoreSessionStore(app.moonveilDataStore)) }
}

@Composable
fun RulesScreen(innerPadding: PaddingValues) {
    val viewModel = runtimeViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val emptyText = stringResource(R.string.rules_empty)
    RuntimeHeader(
        title = stringResource(R.string.rules_title),
        innerPadding = innerPadding,
        error = state.error,
        onRefresh = viewModel::refresh,
    ) {
        if (state.rules.isEmpty()) {
            emptyRuntimeCard(emptyText)
        } else {
            item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.rules_search)) }, singleLine = true)
            }
            val matches = state.rules.filter {
                it.type.contains(query, true) || it.payload.contains(query, true) || it.policy.contains(query, true)
            }
            items(matches) { rule -> RuleCard(rule) }
        }
    }
    LaunchedEffect(Unit) { viewModel.show(RuntimePage.Rules) }
}

@Composable
fun ConnectionsScreen(innerPadding: PaddingValues) {
    val app = LocalContext.current.applicationContext
    val viewModel = runtimeViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val active = status.session
    val configs = remember { ConfigRepository(app) }
    val pipeline = remember { ConfigGenerationPipeline(app) }
    var saving by remember(active) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var selected by remember(active) { mutableStateOf<ConnectionInfo?>(null) }
    var editing by remember(active) { mutableStateOf<ConfigDocument?>(null) }
    var failure by remember(active) { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val emptyText = stringResource(if (state.core == CoreType.Xray) R.string.connections_stats_only else R.string.connections_empty)
    LaunchedEffect(Unit) { viewModel.show(RuntimePage.Connections) }
    selected?.let { connection ->
        val doc = editing
        if (doc != null) {
            RuleEditor(doc, suggestions = connection.conditions(doc), saving = saving, onDismiss = { editing = null }) { rule ->
                saving = true
                scope.launch {
                    runCatching {
                        val session = requireNotNull(active)
                        val next = doc.copy(routeRules = listOf(rule) + doc.routeRules)
                        pipeline.validateNative(next, null, session.tunEnabled)
                        check(configs.find(session.profileId)?.revision == session.revision) { app.getString(R.string.session_outdated) }
                        check(session === RuntimeMonitor.status.value.session) { app.getString(R.string.session_changed) }
                        val saved = configs.save(next, "connection")
                        RuntimeMonitor.updates.emit(RuntimeUpdate.Profile(saved.id, saved.revision, session))
                    }.onSuccess { selected = null; editing = null }.onFailure { failure = it.message }
                    saving = false
                }
            }
        } else AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(connection.destination) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(listOf(connection.network.uppercase(), connection.source, connection.destinationIp, connection.destinationAsn,
                        connection.packageName, connection.processName, connection.processPath, connection.startedAt)
                        .filter(String::isNotBlank).joinToString("\n"))
                    if (connection.inboundUser.isNotEmpty()) Text(stringResource(R.string.connection_account, connection.inboundUser))
                    Text(connection.chains.joinToString(" → "))
                    Text(listOf(connection.rule, connection.rulePayload).filter(String::isNotBlank).joinToString(" · "))
                    Text(traffic(app, connection.upload, connection.download))
                    Text(stringResource(R.string.connection_rule_notice))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        runCatching {
                            val current = requireNotNull(configs.find(requireNotNull(active).profileId))
                            check(current.revision == active.revision) { app.getString(R.string.session_outdated) }
                            editing = if (current.nativeSnapshotId == null) current else pipeline.normalize(current)
                        }.onFailure { failure = it.message }
                    }
                }) { Text(stringResource(R.string.config_studio_add_rule)) }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.closeConnection(connection.id); selected = null }) {
                    Text(stringResource(R.string.connection_close))
                }
            },
        )
    }
    failure?.let { message ->
        AlertDialog(onDismissRequest = { failure = null }, text = { Text(RuntimeLog.redact(message)) },
            confirmButton = { TextButton(onClick = { failure = null }) { Text(stringResource(R.string.profile_editor_close)) } })
    }
    RuntimeHeader(
        title = stringResource(R.string.connections_title),
        innerPadding = innerPadding,
        error = state.error,
        onRefresh = viewModel::refresh,
    ) {
        item {
            val stats = state.statistics
            Text(traffic(app, stats.upload, stats.download), style = MaterialTheme.typography.titleMedium)
            stats.memory?.let { Text(stringResource(R.string.runtime_memory, Formatter.formatFileSize(app, it))) }
            stats.uptimeSeconds?.let { Text(stringResource(R.string.runtime_uptime, android.text.format.DateUtils.formatElapsedTime(it))) }
            if (state.core == CoreType.Xray) {
                Text(stringResource(R.string.handler_count, stats.inbounds.size, stats.outbounds.size))
            }
        }
        if (state.connections.isEmpty()) {
            emptyRuntimeCard(emptyText)
        } else {
            item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.connections_search)) }, singleLine = true)
                TextButton(onClick = viewModel::closeAll) { Text(stringResource(R.string.close_all)) }
            }
            val filtered = state.connections.filter {
                listOf(it.destination, it.destinationIp, it.destinationAsn, it.packageName, it.processName, it.processPath,
                    it.inboundUser, it.rule, it.rulePayload).any { field -> field.contains(query, true) }
            }
            items(filtered, key = ConnectionInfo::id) { connection ->
                Card(onClick = { selected = connection }, modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        overlineContent = { Text(listOf(connection.packageName.ifEmpty { connection.processName }, connection.network, connection.rule)
                            .filter(String::isNotEmpty).joinToString(" · ")) },
                        supportingContent = { Text(connection.chains.joinToString(" → ") + "\n" + traffic(app, connection.upload, connection.download)) },
                        trailingContent = {
                            TextButton(onClick = { viewModel.closeConnection(connection.id) }) { Text(stringResource(R.string.connection_close)) }
                        },
                    ) { Text(connection.destination) }
                }
            }
        }
    }
}

private fun traffic(context: android.content.Context, upload: Long, download: Long) =
    "↑ ${Formatter.formatFileSize(context, upload)}   ↓ ${Formatter.formatFileSize(context, download)}"

internal fun ConnectionInfo.conditions(document: ConfigDocument) = buildList {
    fun prefix(ip: String) = ip + if (':' in ip) "/128" else "/32"
    val literalHost = ConfigValidator.validCidr(prefix(host))
    if (host.isNotBlank() && !literalHost) {
        add(RouteCondition.Domain(host))
        add(RouteCondition.DomainSuffix(host))
    }
    val address = prefix(destinationIp.ifBlank { host })
    if (ConfigValidator.validCidr(address)) add(RouteCondition.IpCidr(address))
    document.users.singleOrNull { it.name == inboundUser }?.let { add(RouteCondition.User(it.id)) }
    if (packageName.isNotBlank()) add(RouteCondition.Package(packageName))
    if (processPath.isNotBlank()) add(RouteCondition.ProcessPath(processPath))
    if (destinationPort > 0) add(RouteCondition.Port(destinationPort))
    if (network in setOf("tcp", "udp")) add(RouteCondition.Network(network))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogsScreen(innerPadding: PaddingValues) {
    val context = LocalContext.current
    val viewModel = runtimeViewModel()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val emptyText = stringResource(R.string.logs_empty)
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var level by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val recording by RuntimeLog.recording.collectAsStateWithLifecycle()
    var archive by rememberSaveable { mutableStateOf<String?>(null) }
    var showArchives by rememberSaveable { mutableStateOf(false) }
    var captures by remember { mutableStateOf<List<java.io.File>>(emptyList()) }
    var saved by remember { mutableStateOf<List<LogEntry>>(emptyList()) }
    var delete by remember { mutableStateOf<List<java.io.File>?>(null) }
    fun refresh() {
        scope.launch { captures = withContext(Dispatchers.IO) { RuntimeLog.recordings(context.cacheDir) } }
    }
    LaunchedEffect(recording) { refresh() }
    LaunchedEffect(archive, captures) {
        saved = emptyList()
        val file = captures.find { it.name == archive } ?: return@LaunchedEffect
        try {
            saved = withContext(Dispatchers.IO) { RuntimeLog.read(file) }
        } catch (failure: java.io.IOException) {
            error = RuntimeLog.redact(failure.message.orEmpty())
        }
    }
    val visible = (if (archive == null) logs else saved).asReversed().filter {
        (level.isEmpty() || it.level == level) && (it.message.contains(query, true) || it.level.contains(query, true))
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { output ->
                        visible.asReversed().forEach { log ->
                            output.write("${java.time.Instant.ofEpochMilli(log.timestamp)} [${log.level}] ${RuntimeLog.redact(log.message)}\n")
                        }
                    }
                }
            }.onFailure { error = it.message }
        }
    }
    delete?.let { files ->
        val cancel = remember { FocusRequester() }
        ModalBottomSheet(onDismissRequest = { delete = null }) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(if (files.isEmpty()) R.string.log_confirm_clear else R.string.log_confirm_delete),
                    style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { delete = null }, modifier = Modifier.focusRequester(cancel)) {
                        Text(stringResource(R.string.profile_cancel))
                    }
                    Button(colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError), onClick = {
                        delete = null
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    if (files.isEmpty()) RuntimeLog.clear()
                                    for (file in files) if (!file.delete()) throw java.io.IOException("无法删除录制文件")
                                }
                            } catch (failure: java.io.IOException) {
                                error = RuntimeLog.redact(failure.message.orEmpty())
                            } finally {
                                if (files.any { it.name == archive }) archive = null
                                refresh()
                            }
                        }
                    }) { Text(stringResource(R.string.profile_delete)) }
                }
                LaunchedEffect(Unit) { cancel.requestFocus() }
            }
        }
    }
    RuntimeHeader(title = stringResource(R.string.logs_title), innerPadding = innerPadding, error = error, onRefresh = null) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (archive == null) TextButton(enabled = recording != null || status.session != null, onClick = {
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                if (recording == null) RuntimeLog.startRecording(context.cacheDir)
                                else RuntimeLog.stopRecording()
                            }
                        } catch (failure: java.io.IOException) {
                            error = RuntimeLog.redact(failure.message.orEmpty())
                        }
                    }
                }) { Text(stringResource(if (recording == null) R.string.log_capture else R.string.log_stop_capture)) }
                if (captures.isNotEmpty()) TextButton(onClick = { showArchives = !showArchives }) {
                    Text(stringResource(R.string.log_history, captures.size))
                }
                if (archive != null) TextButton(onClick = { archive = null; showArchives = false }) {
                    Text(stringResource(R.string.log_live))
                }
            }
            captures.find { it.name == archive }?.let { file ->
                Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(file.lastModified())))
            }
            if (showArchives && captures.isNotEmpty()) {
                TextButton(onClick = { delete = captures }) { Text(stringResource(R.string.log_delete_all)) }
                for (file in captures) {
                    ListItem(
                        modifier = Modifier.clickable { archive = file.name; showArchives = false },
                        supportingContent = { Text(Formatter.formatShortFileSize(context, file.length())) },
                        trailingContent = {
                            TextButton(onClick = { delete = listOf(file) }) { Text(stringResource(R.string.profile_delete)) }
                        },
                    ) { Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(file.lastModified()))) }
                }
            }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.logs_search)) }, singleLine = true)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("error", "warning", "info", "debug").forEach { name ->
                    FilterChip(level == name, { level = if (level == name) "" else name }, { Text(name) })
                }
            }
            FlowRow {
                TextButton(onClick = { export.launch("moonveil.log") }, enabled = visible.isNotEmpty()) {
                    Text(stringResource(R.string.logs_export))
                }
                if (archive == null) TextButton(onClick = { delete = emptyList() }) { Text(stringResource(R.string.logs_clear)) }
                if (status.session?.coreType == CoreType.Xray) {
                    TextButton(onClick = viewModel::restartLogger) { Text(stringResource(R.string.logs_restart)) }
                }
            }
        }
        if (visible.isEmpty()) emptyRuntimeCard(emptyText) else items(visible) { LogCard(it) }
    }
}

@Composable
private fun RuntimeHeader(
    title: String,
    innerPadding: PaddingValues,
    error: String?,
    onRefresh: (() -> Unit)?,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            if (onRefresh != null) IconButton(onClick = onRefresh) {
                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.runtime_refresh))
            }
        }
        if (error != null) {
            Text(
                text = "${stringResource(R.string.runtime_error)}: $error",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.emptyRuntimeCard(text: String) {
    item {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun RuleCard(rule: RuleInfo) {
    ListItem(
        overlineContent = {
            Text(rule.hitCount?.let { stringResource(R.string.rules_hits, rule.type, it) } ?: rule.type)
        },
        supportingContent = { Text(rule.payload) },
    ) {
        Text(rule.policy)
    }
}

@Composable
private fun LogCard(log: LogEntry) {
    ListItem(
        overlineContent = { Text("${java.text.DateFormat.getTimeInstance().format(java.util.Date(log.timestamp))} · ${log.level}") },
    ) { Text(log.message) }
}
