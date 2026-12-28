package com.tikara.moonveil.ui.config

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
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
    val files = document.files
    var path by rememberSaveable { mutableStateOf("") }
    var original by rememberSaveable { mutableStateOf<String?>(null) }
    var source by rememberSaveable { mutableStateOf<Uri?>(null) }
    var export by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<Pair<String, String>?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.perform {
            path = withContext(Dispatchers.IO) {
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
    editor?.let { (name, text) ->
        ConfigTextEditor(name, text, { editor = null }) { repository.putFile(document, name, it.encodeToByteArray()) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val old = original
        val uri = source
        if (old != null || uri != null) {
            val conflict = path != old && path in files
            OutlinedTextField(path, { path = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.file_path)) },
                placeholder = { Text("rules/local.yaml") }, isError = conflict)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = path.isNotBlank() && path != old, onClick = {
                    val target = path
                    model.perform {
                        if (uri != null) repository.importFile(document, target, uri)
                        else {
                            val id = files.getValue(requireNotNull(old))
                            repository.save(document.copy(files = files - old + (target to id)), "rename")
                        }
                        source = null
                        original = null
                    }
                }) {
                    Text(stringResource(when {
                        conflict -> R.string.file_replace
                        old != null -> R.string.file_rename
                        else -> R.string.import_geo
                    }))
                }
                TextButton(onClick = { source = null; original = null }) { Text(stringResource(R.string.profile_cancel)) }
            }
        } else {
            Text(stringResource(R.string.files_hint), style = MaterialTheme.typography.bodySmall)
            Button(onClick = { pick.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.import_file)) }
        }
        for ((name, id) in files.toSortedMap()) {
            ListItem(trailingContent = {
                Box {
                    IconButton(onClick = { menu = name }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more_options)) }
                    DropdownMenu(menu == name, { menu = null }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.file_edit)) }, onClick = {
                            menu = null
                            model.perform {
                                val text = withContext(Dispatchers.IO) {
                                    repository.snapshotFile(document, id).readBytes().decodeToString(throwOnInvalidSequence = true)
                                }
                                editor = name to text
                            }
                        })
                        DropdownMenuItem(text = { Text(stringResource(R.string.file_rename)) }, onClick = {
                            menu = null
                            path = name
                            source = null
                            original = name
                        })
                        DropdownMenuItem(text = { Text(stringResource(R.string.config_studio_export)) }, onClick = {
                            menu = null
                            export = name
                            save.launch(name.substringAfterLast('/'))
                        })
                        DropdownMenuItem(text = { Text(stringResource(R.string.profile_delete)) }, onClick = {
                            menu = null
                            model.perform {
                                val saved = repository.save(document.copy(files = files - name), "remove")
                                val result = snackbar.showSnackbar(strings.getString(R.string.file_removed, name),
                                    strings.getString(R.string.undo), duration = SnackbarDuration.Short)
                                if (result == SnackbarResult.ActionPerformed) repository.save(saved.copy(files = files), "undo")
                            }
                        })
                    }
                }
            }) { Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}
