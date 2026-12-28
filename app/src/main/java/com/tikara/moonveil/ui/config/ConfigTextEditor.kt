package com.tikara.moonveil.ui.config

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tikara.moonveil.R
import com.tikara.moonveil.core.runtime.RuntimeLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class ConfigDraft(
    val title: String,
    private val scope: CoroutineScope,
    private val read: suspend () -> String,
    private val write: suspend (String) -> Unit,
) {
    var input by mutableStateOf<TextFieldValue?>(null)
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
        private set

    private fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = RuntimeLog.redact(failure.message.orEmpty()).ifBlank { failure.javaClass.simpleName }
            } finally {
                busy = false
            }
        }
    }

    fun load() = run { input = TextFieldValue(read()) }

    fun save(close: () -> Unit) = run {
        write(requireNotNull(input).text)
        close()
    }
}

@Composable
internal fun ConfigTextEditor(draft: ConfigDraft, close: () -> Unit) {
    val input = draft.input
    val saving = input != null && draft.busy
    BackHandler { if (!saving) close() }
    Column(
        Modifier.fillMaxSize().safeContentPadding().imePadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(draft.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (input != null) {
            OutlinedTextField(
                value = input,
                onValueChange = {
                    if (input.text != it.text) draft.error = null
                    draft.input = it
                },
                modifier = Modifier.fillMaxWidth().weight(1f),
                readOnly = saving,
                isError = draft.error != null,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        } else if (draft.busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        draft.error?.let {
            Text(it, Modifier.weight(if (input == null) 1f else 0.4f, fill = false).verticalScroll(rememberScrollState()),
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(enabled = !saving, onClick = close) { Text(stringResource(R.string.profile_editor_close)) }
            if (input == null) {
                if (!draft.busy) Button(onClick = draft::load) { Text(stringResource(R.string.retry)) }
            } else {
                Button(enabled = !saving && input.text.isNotBlank(), onClick = { draft.save(close) }) {
                    if (saving) CircularProgressIndicator(Modifier.size(20.dp))
                    else Text(stringResource(R.string.profile_editor_save))
                }
            }
        }
    }
}
