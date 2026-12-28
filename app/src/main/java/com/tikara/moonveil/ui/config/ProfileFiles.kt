package com.tikara.moonveil.ui.config

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tikara.moonveil.R
import com.tikara.moonveil.core.config.ConfigDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ProfileFiles(document: ConfigDocument, model: ConfigStudioViewModel, snackbar: SnackbarHostState) {
    val resolver = LocalContext.current.contentResolver
    val strings = LocalResources.current
    val repository = model.repository
    val cached by produceState(emptySet<String>(), document) { value = repository.cachedFiles(document).keys }
    val files = document.files.keys + cached
    var folder by rememberSaveable { mutableStateOf("") }
    val entries = remember(folder, files) {
        files.filter { it.startsWith(folder) }
            .map { folder + it.removePrefix(folder).substringBefore('/') }
            .distinct().sortedWith(compareBy({ it in files }, { it }))
    }
    var path by rememberSaveable { mutableStateOf("") }
    var original by rememberSaveable { mutableStateOf<String?>(null) }
    var source by rememberSaveable { mutableStateOf<Uri?>(null) }
    var export by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.perform {
            if (path.isEmpty()) path = folder + withContext(Dispatchers.IO) {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }.orEmpty()
            }
            source = uri
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val name = export
        export = null
        if (uri != null && name != null) model.perform { repository.exportFile(document, name, uri) }
    }

    fun parent(name: String) = name.take(name.trimEnd('/').lastIndexOf('/') + 1)
    fun goUp() { folder = parent(folder) }
    fun cancel() {
        source = null
        original = null
    }
    var saving by remember { mutableStateOf(false) }
    val editing = original != null || source != null
    BackHandler(enabled = editing || folder.isNotEmpty()) {
        if (!saving) { if (editing) cancel() else goUp() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val old = original
        val uri = source
        if (editing) {
            val conflict = path != old && path in files && (old == null || old in files)
            OutlinedTextField(path, { path = it }, Modifier.fillMaxWidth(), singleLine = true, readOnly = saving,
                label = { Text(stringResource(R.string.file_path)) },
                placeholder = { Text("rules/local.yaml") })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !saving && path.isNotBlank() && path != old, onClick = {
                    val target = path
                    saving = true
                    model.perform {
                        try {
                            if (uri != null) repository.importFile(document, target, uri)
                            else repository.changePath(document, requireNotNull(old), target, replace = conflict)
                            folder = parent(target)
                            cancel()
                        } finally {
                            saving = false
                        }
                    }
                }) {
                    if (saving) CircularProgressIndicator(Modifier.size(20.dp))
                    else Text(stringResource(when {
                        conflict -> R.string.file_replace
                        old != null -> R.string.file_rename
                        else -> R.string.import_geo
                    }))
                }
                TextButton(enabled = !saving, onClick = ::cancel) { Text(stringResource(R.string.profile_cancel)) }
            }
            return@Column
        }
        Text(stringResource(R.string.files_hint), style = MaterialTheme.typography.bodySmall)
        Button(onClick = { path = ""; pick.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.file_add)) }
        if (folder.isNotEmpty()) {
            TextButton(onClick = ::goUp) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.file_parent))
                Text(folder, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        for (name in entries) {
            val label = name.removePrefix(folder)
            val directory = name !in files
            val downloaded = name in cached || cached.any { it.startsWith("$name/") }
            ListItem(modifier = Modifier.clickable(onClickLabel = if (directory) null else stringResource(R.string.file_edit)) {
                if (directory) folder = "$name/" else model.edit(document, name)
            }, trailingContent = {
                if (directory && downloaded) Icon(Icons.AutoMirrored.Filled.ArrowForward, null) else Box {
                    IconButton(onClick = { menu = name }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more_options)) }
                    DropdownMenu(menu == name, { menu = null }) {
                        if (!directory) DropdownMenuItem(text = { Text(stringResource(R.string.file_replace)) }, onClick = {
                            menu = null
                            path = name
                            pick.launch(arrayOf("*/*"))
                        })
                        if (!downloaded) DropdownMenuItem(text = { Text(stringResource(R.string.file_rename)) }, onClick = {
                            menu = null
                            path = name
                            original = name
                        })
                        if (!directory) DropdownMenuItem(text = { Text(stringResource(R.string.config_studio_export)) }, onClick = {
                            menu = null
                            export = name
                            save.launch(name.substringAfterLast('/'))
                        })
                        if (!downloaded) DropdownMenuItem(text = { Text(stringResource(R.string.profile_delete)) }, onClick = {
                            menu = null
                            model.perform {
                                val saved = repository.changePath(document, name)
                                val result = snackbar.showSnackbar(strings.getString(R.string.file_removed, name),
                                    strings.getString(R.string.undo), duration = SnackbarDuration.Short)
                                if (result == SnackbarResult.ActionPerformed) repository.save(saved.copy(files = document.files), "undo")
                            }
                        })
                    }
                }
            }) { Text(if (directory) "$label/" else label, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}
