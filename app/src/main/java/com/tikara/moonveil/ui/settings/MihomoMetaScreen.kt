package com.tikara.moonveil.ui.settings

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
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
