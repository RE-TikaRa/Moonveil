package com.tikara.moonveil.ui.config

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.R
import com.tikara.moonveil.core.config.ConfigCodec
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigLibrary
import com.tikara.moonveil.core.config.ConfigRepository
import com.tikara.moonveil.core.config.ConfigRevisionInfo
import com.tikara.moonveil.core.config.OutboundDefinition
import com.tikara.moonveil.core.generator.CoreGeneratorFactory
import com.tikara.moonveil.core.generator.GenerationContext
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.pipeline.ConfigGenerationPipeline
import com.tikara.moonveil.core.profile.ProfileRepository
import com.tikara.moonveil.core.resource.ResourceRepository
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.runtime.StartRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

internal class ConfigStudioViewModel(context: android.content.Context) : ViewModel() {
    private val pipeline = ConfigGenerationPipeline(context)
    private val profiles = ProfileRepository(context)
    private val resolver = context.contentResolver
    val repository = ConfigRepository(context)
    val resources = ResourceRepository(context).resources
    val library = repository.library.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ConfigLibrary())
    val error = MutableStateFlow<String?>(null)
    val publicKey = MutableStateFlow<String?>(null)

    fun perform(action: suspend () -> Unit) {
        viewModelScope.launch {
            error.value = null
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error.value = RuntimeLog.redact(failure.message ?: failure.javaClass.simpleName)
            }
        }
    }

    fun save(document: ConfigDocument) = perform { repository.save(document) }

    suspend fun read(document: ConfigDocument) = withContext(Dispatchers.IO) {
        if (document.nativeSnapshotId != null) repository.raw(document)
        else JSONObject(ConfigCodec.encode(document)).toString(2)
    }

    fun write(document: ConfigDocument, text: String, onSaved: () -> Unit) = perform {
        withContext(Dispatchers.IO) {
            if (document.nativeSnapshotId != null) {
                pipeline.validateNative(document, text)
                repository.saveNative(document, text, "editor")
            } else {
                val edited = ConfigCodec.decode(text)
                require(edited.id == document.id && edited.revision == document.revision &&
                    edited.nativeSnapshotId == null && edited.source == document.source
                ) { "文档 ID、版本号与来源须保持不变" }
                repository.save(edited)
            }
        }
        onSaved()
    }

    fun delete(document: ConfigDocument, done: () -> Unit) = perform {
        require(RuntimeMonitor.status.value.session?.profileId != document.id) { "请先停止正在使用的配置" }
        repository.delete(document.id)
        if (document.source != null) profiles.scheduleAll()
        done()
    }

    fun restore(id: String, current: Long, version: Long) = perform {
        val restored = repository.restore(id, current, version)
        if (restored.source != null) profiles.scheduleAll()
    }

    fun savePublicKey(destination: Uri) = perform {
        withContext(Dispatchers.IO) {
            val key = requireNotNull(publicKey.value)
            val stream = requireNotNull(resolver.openOutputStream(destination, "wt"))
            stream.bufferedWriter().use { it.appendLine(key) }
            publicKey.value = null
        }
    }

    fun export(id: String, destination: Uri, format: ExportFormat, recipient: Uri?, tun: Boolean) = perform {
        if (format != ExportFormat.Native) {
            repository.export(id, destination, if (format == ExportFormat.Encrypted) requireNotNull(recipient) else null)
            return@perform
        }
        withContext(Dispatchers.IO) {
            val session = pipeline.generate(StartRequest(id, tun))
            val file = File(session.configurationPath)
            try {
                val json = JSONObject(file.readText())
                when (session.coreType) {
                    CoreType.Mihomo -> {
                        json.remove("secret")
                        json.remove("external-controller")
                    }
                    CoreType.SingBox -> json.optJSONObject("experimental")?.remove("clash_api")
                    CoreType.Xray -> json.remove("api")
                }
                val stream = requireNotNull(resolver.openOutputStream(destination, "wt"))
                stream.bufferedWriter().use { it.write(json.toString(2)) }
            } finally {
                pipeline.release(session)
            }
        }
    }
}

internal enum class ExportFormat { Document, Native, Encrypted }

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun ConfigStudioScreen(innerPadding: PaddingValues, tun: Boolean, onStart: (String) -> Unit) {
    val app = LocalContext.current.applicationContext
    val model: ConfigStudioViewModel = viewModel { ConfigStudioViewModel(app) }
    val library by model.library.collectAsStateWithLifecycle()
    val documents = library.documents
    val error by model.error.collectAsStateWithLifecycle()
    val navigator = rememberListDetailPaneScaffoldNavigator<String>()
    val scope = rememberCoroutineScope()
    val selectedId = navigator.currentDestination?.contentKey
    val selected = documents.find { it.id == selectedId }
    val unreadable = library.unreadable.find { it.id == selectedId }
    var create by rememberSaveable { mutableStateOf(false) }
    var importCore by rememberSaveable { mutableStateOf(CoreType.Mihomo) }
    var query by rememberSaveable { mutableStateOf("") }
    var sortByName by rememberSaveable { mutableStateOf(false) }
    var exportId by rememberSaveable { mutableStateOf<String?>(null) }
    var format by rememberSaveable { mutableStateOf(ExportFormat.Document) }
    var exportName by rememberSaveable { mutableStateOf("") }
    var encrypted by rememberSaveable { mutableStateOf<Uri?>(null) }
    var recipient by rememberSaveable { mutableStateOf<Uri?>(null) }
    var chooseRecipient by rememberSaveable { mutableStateOf(false) }

    fun open(document: ConfigDocument) {
        scope.launch { navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, document.id) }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.perform {
            val document = model.repository.import(uri, importCore)
            if (document == null) encrypted = uri else open(document)
        }
    }
    val identityLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val source = encrypted
        encrypted = null
        if (source != null && uri != null) model.perform {
            open(requireNotNull(model.repository.import(source, importCore, uri)))
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val id = exportId
        if (uri != null && id != null) model.export(id, uri, format, recipient, tun)
        exportId = null
        recipient = null
    }
    val recipientLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        chooseRecipient = false
        recipient = uri
        if (uri == null) exportId = null else exportLauncher.launch("$exportName.age")
    }
    if (encrypted != null || chooseRecipient) {
        val decrypt = encrypted != null
        fun dismiss() {
            encrypted = null
            chooseRecipient = false
            exportId = null
        }
        AlertDialog(
            onDismissRequest = ::dismiss,
            text = { Text(stringResource(if (decrypt) R.string.age_import_info else R.string.age_export_info)) },
            confirmButton = {
                Button(onClick = {
                    val launcher = if (decrypt) identityLauncher else recipientLauncher
                    launcher.launch(arrayOf("*/*"))
                }) { Text(stringResource(if (decrypt) R.string.age_identity else R.string.age_recipient)) }
            },
            dismissButton = { TextButton(onClick = ::dismiss) { Text(stringResource(R.string.profile_cancel)) } },
        )
    }
    if (create) {
        CreateConfigDialog(onDismiss = { create = false }) { title, target ->
            create = false
            model.perform {
                open(model.repository.save(ConfigDocument(name = title, targetCore = target,
                    outbounds = listOf(OutboundDefinition.Direct(), OutboundDefinition.Block()))))
            }
        }
    }
    error?.let { message ->
        AlertDialog(onDismissRequest = { model.error.value = null }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { model.error.value = null }) { Text(stringResource(R.string.profile_editor_close)) } })
    }
    NavigableListDetailPaneScaffold(
        navigator = navigator,
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        listPane = {
            AnimatedPane {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Text(stringResource(R.string.config_studio_title), style = MaterialTheme.typography.headlineSmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { create = true }) { Text(stringResource(R.string.config_studio_create)) }
                            TextButton(onClick = {
                                importLauncher.launch(arrayOf("*/*"))
                            }) { Text(stringResource(R.string.config_studio_import)) }
                            GenerateAgeKeys(model)
                            TextButton(onClick = { sortByName = !sortByName }) {
                                Text(stringResource(if (sortByName) R.string.sort_recent else R.string.sort_name))
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CoreType.entries.forEach { core ->
                                FilterChip(importCore == core, { importCore = core }, { Text(core.title()) })
                            }
                        }
                        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.config_search)) }, singleLine = true)
                    }
                    if (documents.isEmpty() && library.unreadable.isEmpty()) item {
                        Text(stringResource(R.string.config_studio_empty))
                    }
                    items(library.unreadable.filter { it.name.contains(query, true) }, key = { it.id }) { entry ->
                        Card(onClick = {
                            scope.launch { navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, entry.id) }
                        }, modifier = Modifier.fillMaxWidth()) {
                            ListItem(supportingContent = {
                                Text(stringResource(R.string.unreadable_revision, entry.revision), color = MaterialTheme.colorScheme.error)
                            }) { Text(entry.name) }
                        }
                    }
                    val visible = documents.filter { it.name.contains(query, true) || it.nodes.any { n -> n.name.contains(query, true) } }
                    items(if (sortByName) visible.sortedBy { it.name.lowercase() } else visible, key = ConfigDocument::id) { document ->
                        Card(onClick = { open(document) }, modifier = Modifier.fillMaxWidth()) {
                            ListItem(overlineContent = { Text(document.targetCore.title()) },
                                supportingContent = { Text(stringResource(R.string.config_studio_revision, document.revision)) },
                                trailingContent = {
                                    TextButton(onClick = { onStart(document.id) },
                                        enabled = document.source == null || document.nativeSnapshotId != null
                                    ) { Text(stringResource(R.string.profile_start)) }
                                }) { Text(document.name) }
                        }
                    }
                }
            }
        },
        detailPane = {
            AnimatedPane {
                if (unreadable != null) {
                    val history by remember(unreadable.id) { model.repository.revisions(unreadable.id) }
                        .collectAsStateWithLifecycle(emptyList())
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
                        item {
                            Text(unreadable.name, style = MaterialTheme.typography.headlineSmall)
                            Text(stringResource(R.string.recover_revision_info))
                        }
                        items(history, key = { it.revision }) { version ->
                            RevisionItem(version, true) {
                                model.restore(unreadable.id, unreadable.revision, version.revision)
                            }
                        }
                    }
                } else if (selected == null) {
                    Text(stringResource(R.string.select_config), modifier = Modifier.padding(24.dp))
                } else key(selected.id) {
                    ConfigDetails(selected, model, tun, { onStart(selected.id) }, { target ->
                        format = target
                        exportId = selected.id
                        val extension = if (target == ExportFormat.Native || selected.nativeSnapshotId != null) {
                            selected.targetCore.configExtension
                        } else "json"
                        exportName = "${selected.name}.$extension"
                        if (target == ExportFormat.Encrypted) chooseRecipient = true else exportLauncher.launch(exportName)
                    }, ::open) { scope.launch { navigator.navigateBack() } }
                }
            }
        },
    )
}

@Composable
internal fun CoreType.title() = stringResource(when (this) {
    CoreType.Mihomo -> R.string.profile_core_mihomo
    CoreType.Xray -> R.string.profile_core_xray
    CoreType.SingBox -> R.string.profile_core_sing_box
})

internal enum class Section(val label: Int) {
    Nodes(R.string.nodes_title),
    Outbounds(R.string.outbounds_title),
    Rules(R.string.nav_rules),
    Inbounds(R.string.inbounds_title),
    Users(R.string.rule_user),
    Dns(R.string.settings_dns_title),
    Resources(R.string.provider_managed_title),
    Transforms(R.string.transforms_title),
    History(R.string.revision_history),
}

@Composable
private fun ConfigDetails(
    document: ConfigDocument,
    model: ConfigStudioViewModel,
    tun: Boolean,
    onStart: () -> Unit,
    export: (ExportFormat) -> Unit,
    open: (ConfigDocument) -> Unit,
    back: () -> Unit,
) {
    val context = LocalContext.current
    val native = document.nativeSnapshotId != null
    val available = document.source == null || native
    val sections = Section.entries.filter { document.source == null && !native || it in setOf(Section.Transforms, Section.History) }
    var section by rememberSaveable { mutableStateOf(sections.first()) }
    var editing by remember { mutableStateOf<Pair<ConfigDocument, String>?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val resources by model.resources.collectAsStateWithLifecycle(emptyList())
    val usage = remember(document) { document.usage() }
    val collapsed = rememberSaveable(document.id) { mutableStateListOf<String>() }
    val validation = remember(document, tun, resources) {
        if (native) null else CoreGeneratorFactory().create(document.targetCore).validate(document,
            GenerationContext(context.cacheDir, tunEnabled = tun, platformPolicy = document.platformPolicy,
                resourceFiles = resources.filter { it.localPath != null }.associate { it.id to File(context.filesDir, it.localPath!!) }))
    }
    editing?.let { (original, content) ->
        var text by remember { mutableStateOf(content) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(original.name) },
            text = {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = 10, maxLines = 20,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
            },
            confirmButton = {
                Button(onClick = { model.write(original, text) { editing = null } }) { Text(stringResource(R.string.profile_save)) }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.profile_cancel)) } },
        )
    }
    if (deleting) {
        AlertDialog(onDismissRequest = { deleting = false },
            text = { Text(stringResource(R.string.delete_document, document.name)) },
            confirmButton = { Button(onClick = { deleting = false; model.delete(document, back) }) { Text(stringResource(R.string.profile_delete)) } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.profile_cancel)) } })
    }
    val history = if (section == Section.History) {
        remember(document.id) { model.repository.revisions(document.id) }.collectAsStateWithLifecycle(emptyList()).value
    } else emptyList()
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<Editor?>(null) }
    dialog?.let { editor ->
        ConfigEditor(document, editor, onDismiss = { dialog = null }) { updated ->
            model.perform {
                model.repository.save(updated)
                dialog = null
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(document.name, style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.config_studio_revision, document.revision), color = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.config_studio_core, document.targetCore.title()), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!native && document.source == null) CoreType.entries.forEach { target ->
                    FilterChip(target == document.targetCore, {
                        model.save(document.copy(targetCore = target, acknowledgedCapabilities = emptySet()))
                    }, { Text(target.title()) })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = onStart, enabled = available && validation?.isValid != false) {
                    Text(stringResource(if (tun) R.string.profile_start_tun else R.string.config_studio_generate))
                }
                TextButton(enabled = available, onClick = { model.perform { editing = document to model.read(document) } }) {
                    Text(stringResource(if (native) R.string.profile_editor_title else R.string.edit_json))
                }
                if (native) TextButton(onClick = { model.perform { open(model.repository.normalize(document)) } }) {
                    Text(stringResource(R.string.normalize_config))
                }
                TextButton(enabled = available, onClick = { export(ExportFormat.Document) }) {
                    Text(stringResource(R.string.config_studio_export))
                }
                TextButton(enabled = available, onClick = { export(ExportFormat.Encrypted) }) {
                    Text(stringResource(R.string.age_export))
                }
                if (!native) TextButton(enabled = available, onClick = { export(ExportFormat.Native) }) {
                    Text(stringResource(R.string.export_native))
                }
                TextButton(enabled = available, onClick = { model.perform { open(model.repository.duplicate(document)) } }) {
                    Text(stringResource(R.string.copy_config))
                }
                TextButton(onClick = { deleting = true }) { Text(stringResource(R.string.profile_delete)) }
            }
            if (!available) Text(stringResource(R.string.update_first))
            if (validation?.isValid == false) {
                Text(stringResource(R.string.config_studio_invalid, validation.issues.size), color = MaterialTheme.colorScheme.error)
                validation.issues.forEach { issue ->
                    Text("${issue.path} · ${issue.message}", style = MaterialTheme.typography.bodyMedium)
                    issue.capability?.let { capability ->
                        TextButton(onClick = { model.save(document.copy(
                            acknowledgedCapabilities = document.acknowledgedCapabilities + capability)) }) {
                            Text(stringResource(R.string.accept_mapping))
                        }
                    }
                }
            }
        }
        stickyHeader {
            androidx.compose.material3.Surface {
                LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(sections) { item ->
                        FilterChip(item == section, { section = item; scope.launch { state.scrollToItem(1) } },
                            { Text(stringResource(item.label)) })
                    }
                }
            }
        }
        when (section) {
            Section.History -> items(history, key = { it.revision }) { version ->
                RevisionItem(version, version.revision != document.revision) {
                    model.restore(document.id, document.revision, version.revision)
                }
            }
            Section.Resources -> resourceItems(document, resources, usage, model::save)
            else -> editorItems(document, section, usage, collapsed, { dialog = it }, model::save)
        }
    }
}

@Composable
private fun RevisionItem(version: ConfigRevisionInfo, canRestore: Boolean, restore: () -> Unit) {
    ListItem(
        supportingContent = { Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(version.createdAt))) },
        trailingContent = {
            if (canRestore) TextButton(onClick = restore) { Text(stringResource(R.string.restore_version)) }
        },
    ) { Text(stringResource(R.string.config_studio_revision, version.revision)) }
}

@Composable
private fun GenerateAgeKeys(model: ConfigStudioViewModel) {
    var generate by rememberSaveable { mutableStateOf(false) }
    val publicKey by model.publicKey.collectAsStateWithLifecycle()
    val saveIdentity = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        generate = false
        if (uri != null) model.perform { model.publicKey.value = model.repository.generateIdentity(uri) }
    }
    val saveRecipient = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) model.savePublicKey(uri)
    }
    TextButton(onClick = { generate = true }) { Text(stringResource(R.string.age_generate)) }
    if (generate || publicKey != null) {
        fun dismiss() {
            generate = false
            model.publicKey.value = null
        }
        AlertDialog(
            onDismissRequest = ::dismiss,
            title = { Text(stringResource(R.string.age_generate)) },
            text = { Text(stringResource(if (publicKey == null) R.string.age_generate_info else R.string.age_public_info)) },
            confirmButton = {
                Button(onClick = {
                    if (publicKey == null) saveIdentity.launch("moonveil-identity.txt")
                    else saveRecipient.launch("moonveil-recipient.txt")
                }) { Text(stringResource(if (publicKey == null) R.string.age_save_identity else R.string.age_save_recipient)) }
            },
            dismissButton = { TextButton(onClick = ::dismiss) { Text(stringResource(R.string.profile_cancel)) } },
        )
    }
}

@Composable
private fun CreateConfigDialog(
    onDismiss: () -> Unit,
    onCreate: (String, CoreType) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var coreName by rememberSaveable { mutableStateOf(CoreType.Mihomo.name) }
    val core = CoreType.entries.firstOrNull { it.name == coreName } ?: CoreType.Mihomo
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.config_studio_create_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.config_studio_name)) },
                    singleLine = true,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CoreType.entries.forEach { item ->
                        FilterChip(
                            selected = core == item,
                            onClick = { coreName = item.name },
                            label = { Text(item.title()) },
                        )
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.profile_cancel)) } },
        confirmButton = {
            Button(onClick = { onCreate(name.trim(), core) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.config_studio_create))
            }
        },
    )
}
