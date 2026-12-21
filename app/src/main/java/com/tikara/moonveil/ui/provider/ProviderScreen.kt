package com.tikara.moonveil.ui.provider

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.R
import com.tikara.moonveil.core.clash.MihomoRuntimeFactory
import com.tikara.moonveil.core.clash.MihomoRuntimeViewModel
import com.tikara.moonveil.core.model.ProviderInfo

@Composable
fun ProviderScreen(innerPadding: PaddingValues) {
    val viewModel: MihomoRuntimeViewModel = viewModel(factory = MihomoRuntimeFactory(LocalContext.current))
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.refresh() }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.providers_title),
            modifier = Modifier.padding(top = 16.dp),
            style = MaterialTheme.typography.headlineSmall,
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.providers, key = { it.type + it.name }) { provider ->
                ProviderCard(provider) { viewModel.updateProvider(provider.type, provider.name) }
            }
        }
    }
}

@Composable
private fun ProviderCard(provider: ProviderInfo, onUpdate: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        ListItem(
            overlineContent = { Text(provider.type) },
            supportingContent = { Text(provider.vehicleType) },
            trailingContent = {
                TextButton(onClick = onUpdate) {
                    Text(stringResource(R.string.provider_update))
                }
            },
        ) { Text(provider.name) }
    }
}
