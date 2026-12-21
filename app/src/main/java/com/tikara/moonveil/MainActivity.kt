package com.tikara.moonveil

import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import com.tikara.moonveil.ui.theme.MoonveilTheme
import com.tikara.moonveil.ui.profile.ProfilesScreen
import com.tikara.moonveil.ui.proxy.ProxyScreen
import com.tikara.moonveil.ui.settings.SettingsScreen
import com.tikara.moonveil.ui.runtime.ConnectionsScreen
import com.tikara.moonveil.ui.runtime.LogsScreen
import com.tikara.moonveil.ui.runtime.RulesScreen
import com.tikara.moonveil.ui.access.AppAccessScreen
import com.tikara.moonveil.ui.provider.ProviderScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MoonveilTheme {
                MoonveilApp()
            }
        }
    }
}

private enum class MoonveilDestination(
    @StringRes val labelRes: Int,
    val icon: ImageVector,
) {
    Home(R.string.nav_home, Icons.Filled.Home),
    Proxy(R.string.nav_proxy, Icons.AutoMirrored.Filled.List),
    Profiles(R.string.nav_profiles, Icons.AutoMirrored.Filled.List),
    Settings(R.string.nav_settings, Icons.Filled.Settings),
    Rules(R.string.nav_rules, Icons.AutoMirrored.Filled.List),
    Connections(R.string.nav_connections, Icons.AutoMirrored.Filled.List),
    Logs(R.string.nav_logs, Icons.AutoMirrored.Filled.List),
    Access(R.string.settings_access_title, Icons.AutoMirrored.Filled.List),
    Providers(R.string.nav_providers, Icons.AutoMirrored.Filled.List),
}

@Composable
private fun MoonveilApp() {
    val context = LocalContext.current
    var vpnPrepared by rememberSaveable {
        mutableStateOf(VpnService.prepare(context) == null)
    }
    var selectedDestinationName by rememberSaveable {
        mutableStateOf(MoonveilDestination.Home.name)
    }
    val selectedDestination = MoonveilDestination.valueOf(selectedDestinationName)
    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        vpnPrepared = VpnService.prepare(context) == null
    }

    fun requestVpnPermission() {
        val intent: Intent = VpnService.prepare(context) ?: run {
            vpnPrepared = true
            return
        }
        vpnPermissionLauncher.launch(intent)
    }

    NavigationSuiteScaffold(
        navigationSuiteItems = {
            MoonveilDestination.entries.forEach { destination ->
                item(
                    selected = selectedDestination == destination,
                    onClick = { selectedDestinationName = destination.name },
                    icon = {
                        Icon(
                            imageVector = destination.icon,
                            contentDescription = stringResource(destination.labelRes),
                        )
                    },
                    label = { Text(stringResource(destination.labelRes)) },
                )
            }
        },
    ) {
        val innerPadding = PaddingValues(0.dp)
        when (selectedDestination) {
            MoonveilDestination.Home -> HomeScreen(
                innerPadding = innerPadding,
                vpnPrepared = vpnPrepared,
                onRequestVpnPermission = ::requestVpnPermission,
            )
            MoonveilDestination.Profiles -> ProfilesScreen(innerPadding)
            MoonveilDestination.Proxy -> ProxyScreen(innerPadding)
            MoonveilDestination.Settings -> SettingsScreen(innerPadding)
            MoonveilDestination.Rules -> RulesScreen(innerPadding)
            MoonveilDestination.Connections -> ConnectionsScreen(innerPadding)
            MoonveilDestination.Logs -> LogsScreen(innerPadding)
            MoonveilDestination.Access -> AppAccessScreen(innerPadding)
            MoonveilDestination.Providers -> ProviderScreen(innerPadding)
        }
    }
}

@Composable
private fun HomeScreen(
    innerPadding: PaddingValues,
    vpnPrepared: Boolean,
    onRequestVpnPermission: () -> Unit,
) {
    val capabilities = listOf(
        R.string.capability_mihomo,
        R.string.capability_vpn,
        R.string.capability_profiles,
        R.string.capability_proxy,
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painter = painterResource(R.drawable.moonveil_icon),
                    contentDescription = stringResource(R.string.moonveil_icon_description),
                    modifier = Modifier.size(72.dp),
                )
                Spacer(Modifier.size(16.dp))
                Column {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.home_subtitle),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = stringResource(R.string.home_core_title),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.home_core_description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = stringResource(
                            if (vpnPrepared) {
                                R.string.home_vpn_permission_granted
                            } else {
                                R.string.home_vpn_permission_required
                            },
                        ),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.home_vpn_permission_description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!vpnPrepared) {
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = onRequestVpnPermission) {
                            Text(stringResource(R.string.home_request_vpn_permission))
                        }
                    }
                }
            }
        }
        items(capabilities) { capabilityRes ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(capabilityRes),
                    modifier = Modifier.padding(18.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

@Composable
private fun SectionScreen(label: String, innerPadding: PaddingValues) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.headlineMedium)
        Text(
            text = stringResource(R.string.section_description),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
