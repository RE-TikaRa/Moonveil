package com.tikara.moonveil

import android.content.Intent
import android.app.ActivityManager
import android.content.ComponentName
import android.content.pm.PackageManager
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
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import com.tikara.moonveil.core.model.CoreState
import com.tikara.moonveil.core.backup.BackupRepository
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.core.runtime.StartRequest
import com.tikara.moonveil.core.settings.AppSettingsFactory
import com.tikara.moonveil.core.settings.AppSettingsViewModel
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import com.tikara.moonveil.core.profile.ProfileViewModel
import com.tikara.moonveil.ui.config.title
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
import com.tikara.moonveil.ui.config.ConfigStudioViewModel
import com.tikara.moonveil.ui.home.HomeScreen
import com.tikara.moonveil.ui.profile.AddProfileSheet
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
            LaunchedEffect(settings.hideAppIcon, settings.hideFromRecents) {
                packageManager.setComponentEnabledSetting(ComponentName(this@MainActivity, "$packageName.Launcher"),
                    if (settings.hideAppIcon) PackageManager.COMPONENT_ENABLED_STATE_DISABLED else PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP)
                getSystemService(ActivityManager::class.java).appTasks.forEach { it.setExcludeFromRecents(settings.hideFromRecents) }
            }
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
                MoonveilApp(settings.tunEnabled, subscription, action, preferences::setTunEnabled) {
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
    Proxies(R.string.nav_proxy, Icons.Filled.Share),
    Config(R.string.nav_profiles, Icons.AutoMirrored.Filled.List),
    Tools(R.string.nav_tools, Icons.Filled.Settings),
}

@Composable
private fun MoonveilApp(defaultTun: Boolean, subscription: Profile?, action: String?, onTunChange: (Boolean) -> Unit, dismiss: () -> Unit) {
    val context = LocalContext.current
    var selectedDestinationName by rememberSaveable {
        mutableStateOf(MoonveilDestination.Home.name)
    }
    val selectedDestination = MoonveilDestination.valueOf(selectedDestinationName)
    val profiles: ProfileViewModel = viewModel { ProfileViewModel(ProfileRepository(context.applicationContext)) }
    val configurations: ConfigStudioViewModel = viewModel { ConfigStudioViewModel(context.applicationContext) }
    val library by configurations.library.collectAsStateWithLifecycle()
    val loading by configurations.loading.collectAsStateWithLifecycle()
    var selectedProfileId by rememberSaveable { mutableStateOf<String?>(null) }
    var addingSubscription by rememberSaveable { mutableStateOf(false) }
    var importingFile by rememberSaveable { mutableStateOf(false) }
    var config by rememberSaveable { mutableIntStateOf(R.string.nav_config_studio) }
    var tools by rememberSaveable { mutableIntStateOf(R.string.nav_connections) }
    LaunchedEffect(action) {
        when (action) {
            ACTION_PROXY -> {
                selectedDestinationName = MoonveilDestination.Proxies.name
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
    subscription?.let { profile ->
        val host = (profile.source as Profile.Source.Url).value.toUri().host.orEmpty()
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.import_subscription)) },
            text = { Text(stringResource(R.string.subscription_confirm, profile.name, profile.coreType.title(), host)) },
            confirmButton = {
                Button(onClick = {
                    profiles.save(profile) {
                        selectedProfileId = it
                        selectedDestinationName = MoonveilDestination.Home.name
                    }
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
    val selected = library.documents.find { it.id == selectedProfileId }
        ?: library.documents.find { it.id == status.session?.profileId }
        ?: library.documents.find { it.id == lastRequest?.profileId }
        ?: library.documents.firstOrNull { it.source == null || it.nativeSnapshotId != null }
        ?: library.documents.firstOrNull()
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }
    fun launch(request: StartRequest) {
        context.startForegroundService(MoonveilVpnService.startIntent(context, request))
        selectedDestinationName = MoonveilDestination.Home.name
        selectedProfileId = request.profileId
    }
    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (VpnService.prepare(context) == null) pendingId?.let { launch(StartRequest(it, true)) }
        pendingId = null
    }

    fun start(request: StartRequest) {
        onTunChange(request.tunEnabled)
        val permission = if (request.tunEnabled) VpnService.prepare(context) else null
        if (permission == null) {
            launch(request)
        } else {
            pendingId = request.profileId
            vpnPermissionLauncher.launch(permission)
        }
    }

    if (addingSubscription) {
        AddProfileSheet(existing = null, onDismissRequest = { addingSubscription = false }) { profile ->
            addingSubscription = false
            profiles.save(profile) {
                selectedProfileId = it
                selectedDestinationName = MoonveilDestination.Home.name
            }
            selectedDestinationName = MoonveilDestination.Config.name
            config = R.string.nav_subscriptions
        }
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
                    label = { Text(stringResource(destination.labelRes), maxLines = 1, softWrap = false) },
                )
            }
        },
    ) {
        val padding = PaddingValues(0.dp)
        val sections = when (selectedDestination) {
            MoonveilDestination.Home -> listOf(R.string.nav_status)
            MoonveilDestination.Proxies -> listOf(R.string.nav_proxy)
            MoonveilDestination.Config -> listOf(R.string.nav_config_studio, R.string.nav_subscriptions, R.string.settings_access_title)
            MoonveilDestination.Tools -> listOf(R.string.nav_connections, R.string.nav_rules, R.string.nav_providers, R.string.nav_logs,
                R.string.nav_diagnostics, R.string.nav_settings)
        }
        val current = when (selectedDestination) {
            MoonveilDestination.Home -> R.string.nav_status
            MoonveilDestination.Proxies -> R.string.nav_proxy
            MoonveilDestination.Config -> config
            MoonveilDestination.Tools -> tools
        }
        Column(Modifier.fillMaxSize().safeContentPadding()) {
            if (sections.size > 1) PrimaryScrollableTabRow(selectedTabIndex = sections.indexOf(current)) {
                for (label in sections) {
                    Tab(selected = label == current, onClick = {
                        when (selectedDestination) {
                            MoonveilDestination.Home, MoonveilDestination.Proxies -> Unit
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
                        status = status,
                        documents = library.documents,
                        selected = selected,
                        tunEnabled = defaultTun,
                        onTunChange = onTunChange,
                        onSelect = { selectedProfileId = it },
                        onConnect = { selected?.let { start(StartRequest(it.id, status.session?.tunEnabled ?: defaultTun)) } },
                        onConfigure = {
                            selectedDestinationName = MoonveilDestination.Config.name
                            config = R.string.nav_config_studio
                        },
                        onSubscribe = { addingSubscription = true },
                        onImport = {
                            importingFile = true
                            selectedDestinationName = MoonveilDestination.Config.name
                            config = R.string.nav_config_studio
                        },
                        onProxies = { selectedDestinationName = MoonveilDestination.Proxies.name },
                        onConnections = {
                            selectedDestinationName = MoonveilDestination.Tools.name
                            tools = R.string.nav_connections
                        },
                        onStop = { context.startService(MoonveilVpnService.stopIntent(context)) },
                        onReload = { context.startService(MoonveilVpnService.reloadIntent(context)) },
                        loading = loading,
                    )
                    R.string.nav_proxy -> ProxyScreen(padding) { selectedDestinationName = MoonveilDestination.Home.name }
                    R.string.nav_rules -> RulesScreen(padding)
                    R.string.nav_config_studio -> ConfigStudioScreen(padding, defaultTun,
                        importRequested = importingFile,
                        onImportHandled = { importingFile = false },
                        onSubscribe = { addingSubscription = true },
                        onImported = {
                            selectedProfileId = it
                            selectedDestinationName = MoonveilDestination.Home.name
                        },
                    ) { start(StartRequest(it, defaultTun)) }
                    R.string.nav_subscriptions -> ProfilesScreen(padding, defaultTun, onImported = {
                        selectedProfileId = it
                        selectedDestinationName = MoonveilDestination.Home.name
                    }, onStart = ::start)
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
