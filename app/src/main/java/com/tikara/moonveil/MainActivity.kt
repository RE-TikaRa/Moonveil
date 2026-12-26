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
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import com.tikara.moonveil.core.model.CoreState
import com.tikara.moonveil.core.backup.BackupRepository
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.core.runtime.RuntimeStatus
import com.tikara.moonveil.core.runtime.StartRequest
import com.tikara.moonveil.core.settings.AppSettingsFactory
import com.tikara.moonveil.core.settings.AppSettingsViewModel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.tikara.moonveil.core.profile.ProfileViewModel
import com.tikara.moonveil.ui.config.title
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.window.core.layout.WindowSizeClass
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.profile.moonveilDataStore
import com.tikara.moonveil.core.profile.ProfileRepository
import com.tikara.moonveil.core.model.Profile
import com.tikara.moonveil.core.runtime.CoreSessionFactory
import com.tikara.moonveil.core.runtime.LocalProxy
import com.tikara.moonveil.core.runtime.CoreSessionViewModel
import com.tikara.moonveil.core.vpn.MoonveilVpnService
import com.tikara.moonveil.ui.theme.MoonveilTheme
import com.tikara.moonveil.ui.profile.ProfilesScreen
import com.tikara.moonveil.ui.proxy.ProxyScreen
import com.tikara.moonveil.ui.settings.SettingsScreen
import com.tikara.moonveil.ui.runtime.ConnectionsScreen
import com.tikara.moonveil.ui.runtime.LogsScreen
import com.tikara.moonveil.ui.runtime.RulesScreen
import com.tikara.moonveil.ui.access.AppAccessScreen
import com.tikara.moonveil.ui.provider.ProviderScreen
import com.tikara.moonveil.ui.config.ConfigStudioScreen
import com.tikara.moonveil.ui.diagnostics.DiagnosticsScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var subscription by mutableStateOf<Profile?>(null)
    private var action by mutableStateOf<String?>(null)
    private var startupError by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null || savedInstanceState.getBoolean("pendingIntent")) handleIntent(intent)
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    RuntimeLog.open(filesDir)
                    BackupRepository(applicationContext).recoverPendingRestore()
                    ProfileRepository(applicationContext).migrate()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = RuntimeLog.redact(error.message ?: error.javaClass.simpleName)
                withContext(Dispatchers.IO) { RuntimeLog.append("error", message) }
                startupError = message
            }
        }
        setContent {
            val preferences: AppSettingsViewModel = viewModel(factory = AppSettingsFactory(applicationContext))
            val settings by preferences.settings.collectAsStateWithLifecycle()
            val dark = when (settings.theme) {
                "dark" -> true
                "light" -> false
                else -> isSystemInDarkTheme()
            }
            MoonveilTheme(darkTheme = dark, dynamicColor = settings.dynamicColor) {
                startupError?.let { message ->
                    AlertDialog(
                        onDismissRequest = { startupError = null },
                        title = { Text(stringResource(R.string.startup_data_error)) },
                        text = { Text(message) },
                        confirmButton = {
                            TextButton(onClick = { startupError = null }) { Text(stringResource(R.string.profile_editor_close)) }
                        },
                    )
                }
                MoonveilApp(settings.tunEnabled, subscription, action) {
                    subscription = null
                    action = null
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("pendingIntent", subscription != null || action != null)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) {
            if (intent.action in setOf(ACTION_PROXY, ACTION_SUBSCRIPTIONS, ACTION_CONNECTIONS,
                    MoonveilVpnService.ACTION_START, MoonveilVpnService.ACTION_STOP, MoonveilVpnService.ACTION_RELOAD)) {
                subscription = null
                action = intent.action
            }
            return
        }
        val data = intent.data ?: return
        if (data.scheme != "clash" && data.scheme != "clashmeta") return
        if (data.host != "install-config") return
        val url = data.getQueryParameter("url") ?: data.getQueryParameter("src") ?: return
        val address = url.toUri()
        if (address.scheme !in setOf("http", "https") || address.host.isNullOrBlank()) return
        val title = data.getQueryParameter("name")?.takeIf { it.isNotBlank() } ?: address.host.orEmpty()
        val core = data.getQueryParameter("core")?.let { value ->
            CoreType.entries.find { it.directoryName == value } ?: return
        } ?: CoreType.Mihomo
        action = null
        subscription = Profile(name = title, source = Profile.Source.Url(url), coreType = core)
    }
}

private const val ACTION_PROXY = "com.tikara.moonveil.action.PROXY"
private const val ACTION_SUBSCRIPTIONS = "com.tikara.moonveil.action.SUBSCRIPTIONS"
private const val ACTION_CONNECTIONS = "com.tikara.moonveil.action.CONNECTIONS"

private enum class MoonveilDestination(
    @StringRes val labelRes: Int,
    val icon: ImageVector,
) {
    Home(R.string.nav_home, Icons.Filled.Home),
    Config(R.string.nav_profiles, Icons.AutoMirrored.Filled.List),
    Tools(R.string.nav_tools, Icons.Filled.Settings),
}

@Composable
private fun MoonveilApp(defaultTun: Boolean, subscription: Profile?, action: String?, dismiss: () -> Unit) {
    val context = LocalContext.current
    var vpnPrepared by rememberSaveable {
        mutableStateOf(VpnService.prepare(context) == null)
    }
    var selectedDestinationName by rememberSaveable {
        mutableStateOf(MoonveilDestination.Home.name)
    }
    val selectedDestination = MoonveilDestination.valueOf(selectedDestinationName)
    var home by rememberSaveable { mutableIntStateOf(R.string.nav_status) }
    var config by rememberSaveable { mutableIntStateOf(R.string.nav_config_studio) }
    var tools by rememberSaveable { mutableIntStateOf(R.string.nav_connections) }
    LaunchedEffect(action) {
        when (action) {
            ACTION_PROXY -> {
                selectedDestinationName = MoonveilDestination.Home.name
                home = R.string.nav_proxy
            }
            ACTION_SUBSCRIPTIONS -> {
                selectedDestinationName = MoonveilDestination.Config.name
                config = R.string.nav_subscriptions
            }
            ACTION_CONNECTIONS -> {
                selectedDestinationName = MoonveilDestination.Tools.name
                tools = R.string.nav_connections
            }
            else -> return@LaunchedEffect
        }
        dismiss()
    }
    LifecycleResumeEffect(Unit) {
        vpnPrepared = VpnService.prepare(context) == null
        onPauseOrDispose { }
    }
    subscription?.let { profile ->
        val app = context.applicationContext
        val model: ProfileViewModel = viewModel { ProfileViewModel(ProfileRepository(app)) }
        val host = (profile.source as Profile.Source.Url).value.toUri().host.orEmpty()
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.import_subscription)) },
            text = { Text(stringResource(R.string.subscription_confirm, profile.name, profile.coreType.title(), host)) },
            confirmButton = {
                Button(onClick = {
                    model.save(profile)
                    selectedDestinationName = MoonveilDestination.Config.name
                    config = R.string.nav_subscriptions
                    dismiss()
                }) { Text(stringResource(R.string.import_subscription)) }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.profile_cancel)) } },
        )
    }
    val sessionViewModel: CoreSessionViewModel = viewModel(
        factory = CoreSessionFactory(context.moonveilDataStore),
    )
    val status by sessionViewModel.status.collectAsStateWithLifecycle()
    val lastRequest by sessionViewModel.lastRequest.collectAsStateWithLifecycle()
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }
    fun launch(request: StartRequest) {
        context.startForegroundService(MoonveilVpnService.startIntent(context, request))
        selectedDestinationName = MoonveilDestination.Home.name
        home = R.string.nav_status
    }
    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        vpnPrepared = VpnService.prepare(context) == null
        if (vpnPrepared) pendingId?.let { launch(StartRequest(it, true)) }
        pendingId = null
    }

    fun start(request: StartRequest) {
        val permission = if (request.tunEnabled) VpnService.prepare(context) else null
        if (permission == null) {
            launch(request)
        } else {
            pendingId = request.profileId
            vpnPermissionLauncher.launch(permission)
        }
    }

    fun requestVpnPermission() {
        val intent: Intent = VpnService.prepare(context) ?: run {
            vpnPrepared = true
            return
        }
        vpnPermissionLauncher.launch(intent)
    }

    val control = when (action) {
        MoonveilVpnService.ACTION_START -> R.string.home_resume
        MoonveilVpnService.ACTION_STOP -> R.string.home_runtime_stop
        MoonveilVpnService.ACTION_RELOAD -> R.string.home_runtime_reload
        else -> null
    }
    if (control != null) {
        val active = status.session
        val available = status.state != CoreState.Starting && when (action) {
            MoonveilVpnService.ACTION_START -> lastRequest != null && active == null
            else -> active != null
        }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.control_request)) },
            text = {
                val message = when {
                    status.state == CoreState.Starting -> stringResource(R.string.vpn_service_notification_text)
                    active != null -> stringResource(R.string.control_active, active.name)
                    lastRequest == null -> stringResource(R.string.control_no_profile)
                    action == MoonveilVpnService.ACTION_START -> stringResource(R.string.control_resume)
                    else -> stringResource(R.string.home_stopped)
                }
                Text(message)
            },
            confirmButton = {
                Button(enabled = available, onClick = {
                    when (action) {
                        MoonveilVpnService.ACTION_START -> lastRequest?.let(::start)
                        MoonveilVpnService.ACTION_STOP -> context.startService(MoonveilVpnService.stopIntent(context))
                        MoonveilVpnService.ACTION_RELOAD -> context.startService(MoonveilVpnService.reloadIntent(context))
                    }
                    dismiss()
                }) { Text(stringResource(control)) }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.profile_cancel)) } },
        )
    }

    val window = currentWindowAdaptiveInfoV2()
    val navigation = NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(window)
    NavigationSuiteScaffold(
        layoutType = if (navigation == NavigationSuiteType.NavigationRail &&
            window.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_LARGE_LOWER_BOUND)
        ) NavigationSuiteType.NavigationDrawer else navigation,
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
        val padding = PaddingValues(0.dp)
        val sections = when (selectedDestination) {
            MoonveilDestination.Home -> listOf(R.string.nav_status, R.string.nav_proxy, R.string.nav_rules)
            MoonveilDestination.Config -> listOf(R.string.nav_config_studio, R.string.nav_subscriptions, R.string.settings_access_title)
            MoonveilDestination.Tools -> listOf(R.string.nav_connections, R.string.nav_providers, R.string.nav_logs,
                R.string.nav_diagnostics, R.string.nav_settings)
        }
        val current = when (selectedDestination) {
            MoonveilDestination.Home -> home
            MoonveilDestination.Config -> config
            MoonveilDestination.Tools -> tools
        }
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            PrimaryScrollableTabRow(selectedTabIndex = sections.indexOf(current)) {
                for (label in sections) {
                    Tab(selected = label == current, onClick = {
                        when (selectedDestination) {
                            MoonveilDestination.Home -> home = label
                            MoonveilDestination.Config -> config = label
                            MoonveilDestination.Tools -> tools = label
                        }
                    }, text = { Text(stringResource(label)) })
                }
            }
            Box(Modifier.weight(1f)) {
                when (current) {
                    R.string.nav_status -> HomeScreen(
                        innerPadding = padding,
                        vpnPrepared = vpnPrepared,
                        onRequestVpnPermission = ::requestVpnPermission,
                        status = status,
                        lastRequest = lastRequest,
                        onStart = ::start,
                        onConfigure = {
                            selectedDestinationName = MoonveilDestination.Config.name
                            config = R.string.nav_config_studio
                        },
                        onStopCore = { context.startService(MoonveilVpnService.stopIntent(context)) },
                        onReloadCore = { context.startService(MoonveilVpnService.reloadIntent(context)) },
                    )
                    R.string.nav_proxy -> ProxyScreen(padding)
                    R.string.nav_rules -> RulesScreen(padding)
                    R.string.nav_config_studio -> ConfigStudioScreen(padding, defaultTun) { start(StartRequest(it, defaultTun)) }
                    R.string.nav_subscriptions -> ProfilesScreen(padding, ::start)
                    R.string.settings_access_title -> AppAccessScreen(padding)
                    R.string.nav_connections -> ConnectionsScreen(padding)
                    R.string.nav_providers -> ProviderScreen(padding)
                    R.string.nav_logs -> LogsScreen(padding)
                    R.string.nav_diagnostics -> DiagnosticsScreen(padding)
                    R.string.nav_settings -> SettingsScreen(padding)
                }
            }
        }
    }
}

@Composable
private fun PacExport(proxies: List<LocalProxy>) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var selection by remember(proxies) { mutableIntStateOf(0) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-ns-proxy-autoconfig")) { uri ->
        val pac = pending
        pending = null
        if (uri != null && pac != null) scope.launch {
            error = withContext(Dispatchers.IO) {
                try {
                    val output = resolver.openOutputStream(uri, "wt") ?: return@withContext true
                    output.bufferedWriter().use { it.write(pac) }
                    false
                } catch (_: java.io.IOException) {
                    true
                } catch (_: SecurityException) {
                    true
                }
            }
        }
    }
    if (proxies.isEmpty()) {
        Text(stringResource(R.string.pac_no_listener), style = MaterialTheme.typography.bodySmall)
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        proxies.forEachIndexed { index, proxy ->
            val protocol = if (proxy.socks) "SOCKS5" else "HTTP"
            FilterChip(index == selection, { selection = index }, { Text("$protocol ${proxy.address}") })
        }
    }
    TextButton(onClick = {
        error = false
        pending = proxies[selection].pac()
        save.launch("moonveil.pac")
    }) { Text(stringResource(R.string.pac_export)) }
    if (error) Text(stringResource(R.string.pac_export_error), color = MaterialTheme.colorScheme.error)
}

@Composable
private fun HomeScreen(
    innerPadding: PaddingValues,
    vpnPrepared: Boolean,
    onRequestVpnPermission: () -> Unit,
    status: RuntimeStatus,
    lastRequest: StartRequest?,
    onStart: (StartRequest) -> Unit,
    onConfigure: () -> Unit,
    onStopCore: () -> Unit,
    onReloadCore: () -> Unit,
) {
    val activeSession = status.session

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
                        text = when (val state = status.state) {
                            is CoreState.Running -> "${activeSession?.name} · ${state.version}"
                            CoreState.Starting -> stringResource(R.string.vpn_service_notification_text)
                            CoreState.Stopped -> stringResource(R.string.home_stopped)
                            is CoreState.Failed -> stringResource(R.string.vpn_service_notification_error)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    status.error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                    }
                    if (activeSession == null && status.state != CoreState.Starting) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 12.dp)) {
                            if (lastRequest != null) {
                                Button(onClick = { onStart(lastRequest) }) { Text(stringResource(R.string.home_resume)) }
                            }
                            TextButton(onClick = onConfigure) { Text(stringResource(R.string.nav_profiles)) }
                        }
                    }
                }
            }
        }
        if (activeSession != null) {
            item {
                val coreName = when (activeSession.coreType) {
                    CoreType.Mihomo -> stringResource(R.string.profile_core_mihomo)
                    CoreType.Xray -> stringResource(R.string.profile_core_xray)
                    CoreType.SingBox -> stringResource(R.string.profile_core_sing_box)
                }
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Text(
                            text = stringResource(R.string.home_runtime_active, coreName),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = if (activeSession.tunEnabled) {
                                stringResource(R.string.home_runtime_tun)
                            } else {
                                stringResource(R.string.home_runtime_proxy)
                            },
                            modifier = Modifier.padding(top = 8.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        PacExport(activeSession.localProxies)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = onReloadCore) {
                                Text(stringResource(R.string.home_runtime_reload))
                            }
                            TextButton(onClick = onStopCore) {
                                Text(stringResource(R.string.home_runtime_stop))
                            }
                        }
                    }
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
    }
}
