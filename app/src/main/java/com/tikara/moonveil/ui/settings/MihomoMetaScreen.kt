package com.tikara.moonveil.ui.settings

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tikara.moonveil.core.resource.ResourceKind
import com.tikara.moonveil.core.resource.ResourceViewModel
import com.tikara.moonveil.core.resource.ResourceViewModelFactory
import com.tikara.moonveil.core.resource.localGeo
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.R
import com.tikara.moonveil.core.config.Age
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun GeoFiles() {
    val model: ResourceViewModel = viewModel(factory = ResourceViewModelFactory(LocalContext.current))
    val files by model.resources.collectAsStateWithLifecycle()
    val error by model.status.collectAsStateWithLifecycle()
    val busy by model.importing.collectAsStateWithLifecycle()
    var pending by rememberSaveable { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.importGeo(pending, uri)
    }
    Text(stringResource(R.string.meta_geo_files), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.geo_scope), style = MaterialTheme.typography.bodyMedium)
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    for (type in ResourceKind.Geo.formats) {
        val file = files.firstOrNull { it.localGeo && it.type == type }
        ListItem(supportingContent = {
            file?.lastSuccessAt?.let { Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it))) }
        }, trailingContent = {
            TextButton(enabled = busy == null, onClick = { pending = type; picker.launch(arrayOf("*/*")) }) {
                if (busy == type) CircularProgressIndicator() else Text(stringResource(R.string.import_geo))
            }
        }) { Text(type) }
    }
}

// Keep private keys out of saved instance state.
internal class AgeKeys : ViewModel() {
    val identity = TextFieldState()
    var recipient by mutableStateOf("")
}

@Composable
internal fun AgeKeyHelper(back: () -> Unit) {
    val context = LocalContext.current
    val keys = viewModel<AgeKeys>()
    val scope = rememberCoroutineScope()
    var derived by remember { mutableStateOf<String?>(null) }
    var valid by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val identity = keys.identity.text.toString()
    val recipient = keys.recipient
    LaunchedEffect(identity) {
        derived = if (identity.isBlank()) null else withContext(Dispatchers.Default) { Age.publicKeys(identity) }
    }
    LaunchedEffect(recipient) {
        valid = recipient.isNotBlank() && withContext(Dispatchers.Default) { Age.validRecipients(recipient) }
    }
    fun generate(hybrid: Boolean) {
        busy = true
        copied = false
        scope.launch {
            try {
                val (secret, public) = withContext(Dispatchers.Default) { Age.generateKeyPair(hybrid) }
                keys.identity.setTextAndPlaceCursorAtEnd(secret)
                keys.recipient = public
                failed = false
            } catch (_: IllegalArgumentException) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    fun copy(text: String, sensitive: Boolean) {
        val clip = ClipData.newPlainText("age", text)
        if (sensitive) clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        copied = true
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = back) { Text(stringResource(R.string.mihomo_meta_settings)) }
        Text(stringResource(R.string.meta_age_helper), style = MaterialTheme.typography.titleLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { generate(false) }, enabled = !busy) { Text(stringResource(R.string.age_generate_x25519)) }
            Button(onClick = { generate(true) }, enabled = !busy) { Text(stringResource(R.string.meta_age_generate)) }
        }
        if (failed) Text(stringResource(R.string.age_generation_failed), color = MaterialTheme.colorScheme.error)
        OutlinedSecureTextField(keys.identity, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.meta_age_private)) }, isError = identity.isNotBlank() && derived == null)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { copy(identity, true) }, enabled = derived != null) { Text(stringResource(R.string.meta_age_copy)) }
            TextButton(onClick = { keys.recipient = requireNotNull(derived) }, enabled = derived != null) {
                Text(stringResource(R.string.age_derive))
            }
        }
        OutlinedTextField(recipient, { keys.recipient = it; valid = false; copied = false }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.meta_age_public)) }, maxLines = 4, isError = recipient.isNotBlank() && !valid)
        TextButton(onClick = { copy(recipient, false) }, enabled = valid) { Text(stringResource(R.string.meta_age_copy)) }
        if (copied) Text(stringResource(R.string.age_copied))
    }
}
