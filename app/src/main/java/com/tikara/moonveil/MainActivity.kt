package com.tikara.moonveil

import android.content.Intent
import android.app.ActivityManager
import android.content.ComponentName
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.selection.toggleable
import com.tikara.moonveil.core.access.ControlAccess
import com.tikara.moonveil.core.access.ControlApp
import com.tikara.moonveil.core.model.CoreState
import com.tikara.moonveil.core.backup.BackupRepository
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.core.runtime.LogRecordingService
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.runtime.StartRequest
import com.tikara.moonveil.core.settings.AppSettingsStore
import com.tikara.moonveil.core.settings.AppSettingsViewModel
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import com.tikara.moonveil.core.profile.ProfileViewModel
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.window.core.layout.WindowSizeClass
import com.tikara.moonveil.core.profile.moonveilDataStore
import com.tikara.moonveil.core.profile.ProfileRepository
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.diagnostics.StartupHealth
import com.tikara.moonveil.core.diagnostics.startupHealth
import com.tikara.moonveil.ui.profile.subscription
import com.tikara.moonveil.core.runtime.CoreSessionStore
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
import com.tikara.moonveil.ui.config.ConfigTextEditor
import com.tikara.moonveil.ui.home.HomeScreen
import com.tikara.moonveil.ui.profile.AddProfileSheet
import com.tikara.moonveil.ui.diagnostics.DiagnosticsScreen
import com.tikara.moonveil.ui.diagnostics.StartupNotice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private class AppAction(val name: String, val packageName: String?, val uid: Int)

class MainActivity : ComponentActivity() {
    private var subscription by mutableStateOf<ConfigDocument?>(null)
    private var action by mutableStateOf<AppAction?>(null)
    private var startupError by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            if (Build.VERSION.SDK_INT >= 34) handleIntent(intent, launchedFromPackage, launchedFromUid)
            else handleIntent(intent)
        } else if (savedInstanceState?.getBoolean("pendingIntent") == true) handleIntent(intent)
        setContent {
            val health by produceState<StartupHealth?>(null) {
                value = withContext(Dispatchers.IO) {
                    RuntimeLog.open(filesDir)
                    startupHealth()
                }
            }
            val result = health ?: return@setContent
            var acknowledged by rememberSaveable { mutableStateOf(false) }
            var inspect by rememberSaveable { mutableStateOf(false) }
            if (!acknowledged && result.hasIssue) {
                MoonveilTheme {
                    StartupNotice(result) {
                        inspect = it
                        acknowledged = true
                    }
                }
                return@setContent
            }
            val ready by produceState(false) {
                restoreData()
                value = true
            }
            if (!ready) return@setContent
            val preferences = viewModel { AppSettingsViewModel(AppSettingsStore(applicationContext.moonveilDataStore)) }
            val settings = preferences.settings.collectAsStateWithLifecycle().value ?: return@setContent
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
                MoonveilApp(settings.tunEnabled, subscription, action, preferences, inspect) {
                    subscription = null
                    action = null
                }
            }
        }
    }

    private suspend fun restoreData() {
        try {
            withContext(Dispatchers.IO) {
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

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("pendingIntent", subscription != null || action != null)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (Build.VERSION.SDK_INT >= 35) {
            val sender = currentCaller
            handleIntent(intent, sender.`package`, sender.uid)
        } else handleIntent(intent)
    }

    private fun handleIntent(intent: Intent, sender: String? = null, uid: Int = -1) {
        if (intent.action != Intent.ACTION_VIEW) {
            val name = when (val request = intent.action) {
                Intent.ACTION_APPLICATION_PREFERENCES, TileService.ACTION_QS_TILE_PREFERENCES -> Intent.ACTION_APPLICATION_PREFERENCES
                ACTION_PROXY, ACTION_SUBSCRIPTIONS, ACTION_CONNECTIONS, LogRecordingService.OPEN_LOGS,
                MoonveilVpnService.ACTION_START, MoonveilVpnService.ACTION_STOP, MoonveilVpnService.ACTION_RELOAD -> request
                "com.github.metacubex.clash.meta.action.START_CLASH" -> MoonveilVpnService.ACTION_START
                "com.github.metacubex.clash.meta.action.STOP_CLASH" -> MoonveilVpnService.ACTION_STOP
                "com.github.metacubex.clash.meta.action.TOGGLE_CLASH" -> if (RuntimeMonitor.status.value.session == null)
                    MoonveilVpnService.ACTION_START else MoonveilVpnService.ACTION_STOP
                else -> return
            }
            action = AppAction(name, sender, uid)
            subscription = null
            return
        }
        val data = intent.data ?: return
        if (data.scheme !in setOf("clash", "clashmeta")) return
        val profile = data.subscription() ?: run {
            android.widget.Toast.makeText(this, R.string.invalid_subscription_link, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        action = null
        subscription = profile
    }
}
private const val ACTION_PROXY = "com.tikara.moonveil.action.PROXY"
private const val ACTION_SUBSCRIPTIONS = "com.tikara.moonveil.action.SUBSCRIPTIONS"
private const val ACTION_CONNECTIONS = "com.tikara.moonveil.action.CONNECTIONS"

private enum class MoonveilDestination(
    @StringRes val labelRes: Int,
    val icon: ImageVector,
    vararg val tabs: Int,
) {
    Home(R.string.nav_home, Icons.Filled.Home),
    Proxies(R.string.nav_proxy, Icons.Filled.Share),
    Config(R.string.nav_profiles, Icons.AutoMirrored.Filled.List,
        R.string.nav_config_studio, R.string.nav_subscriptions, R.string.settings_access_title),
    Tools(R.string.nav_tools, Icons.Filled.Build,
        R.string.nav_connections, R.string.nav_rules, R.string.nav_providers, R.string.nav_logs, R.string.nav_diagnostics),
    Settings(R.string.nav_settings, Icons.Filled.Settings),
}

@Composable
private fun MoonveilApp(defaultTun: Boolean, subscription: ConfigDocument?, request: AppAction?, preferences: AppSettingsViewModel,
    inspect: Boolean, dismiss: () -> Unit) {
    val context = LocalContext.current
    val action = request?.name
    var selectedDestination by rememberSaveable { mutableStateOf(if (inspect) MoonveilDestination.Tools else MoonveilDestination.Home) }
    val screens = rememberSaveableStateHolder()
    val profiles: ProfileViewModel = viewModel { ProfileViewModel(ProfileRepository(context.applicationContext)) }
    val configurations: ConfigStudioViewModel = viewModel { ConfigStudioViewModel(context.applicationContext) }
    val library by configurations.library.collectAsStateWithLifecycle()
    val loading by configurations.loading.collectAsStateWithLifecycle()
    var addingSubscription by rememberSaveable { mutableStateOf(false) }
    var importingFile by rememberSaveable { mutableStateOf(false) }
    var config by rememberSaveable { mutableIntStateOf(R.string.nav_config_studio) }
    var tools by rememberSaveable { mutableIntStateOf(if (inspect) R.string.nav_diagnostics else R.string.nav_connections) }
    LaunchedEffect(request) {
        when (action) {
            Intent.ACTION_APPLICATION_PREFERENCES -> selectedDestination = MoonveilDestination.Settings
            ACTION_PROXY -> {
                selectedDestination = MoonveilDestination.Proxies
            }
            ACTION_SUBSCRIPTIONS -> {
                selectedDestination = MoonveilDestination.Config
                config = R.string.nav_subscriptions
            }
            ACTION_CONNECTIONS, LogRecordingService.OPEN_LOGS -> {
                selectedDestination = MoonveilDestination.Tools
                tools = if (action == LogRecordingService.OPEN_LOGS) R.string.nav_logs else R.string.nav_connections
            }
            else -> return@LaunchedEffect
        }
        dismiss()
    }
    val sessionViewModel = viewModel { CoreSessionViewModel(context.moonveilDataStore) }
    val status by sessionViewModel.status.collectAsStateWithLifecycle()
    val lastRequest by sessionViewModel.lastRequest.collectAsStateWithLifecycle()
    val selected = library.documents.find { it.id == status.session?.profileId }
        ?: library.documents.find { it.id == lastRequest?.profileId }
        ?: library.documents.firstOrNull { it.source == null || it.nativeSnapshotId != null }
        ?: library.documents.firstOrNull()
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }
    fun launch(request: StartRequest) {
        context.startForegroundService(MoonveilVpnService.startIntent(context, request))
        selectedDestination = MoonveilDestination.Home
    }
    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (VpnService.prepare(context) == null) pendingId?.let { launch(StartRequest(it, true)) }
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

    fun imported(id: String) {
        if (RuntimeMonitor.status.value.session == null) sessionViewModel.choose(id)
        selectedDestination = MoonveilDestination.Home
    }

    if (addingSubscription || subscription != null) {
        fun closeImport() {
            addingSubscription = false
            if (subscription != null) dismiss()
        }
        androidx.compose.runtime.key(subscription?.source?.location) {
            AddProfileSheet(existing = null, incoming = subscription, onDismissRequest = ::closeImport) { profile ->
                closeImport()
                profiles.save(profile, ::imported)
                selectedDestination = MoonveilDestination.Config
                config = R.string.nav_subscriptions
            }
        }
    }

    val control = when (action) {
        MoonveilVpnService.ACTION_START -> R.string.home_connect
        MoonveilVpnService.ACTION_STOP -> R.string.home_runtime_stop
        MoonveilVpnService.ACTION_RELOAD -> R.string.home_runtime_reload
        else -> null
    }
    if (request != null && control != null) {
        val access = viewModel { ControlAccess(context.applicationContext) }
        var caller by remember(request) { mutableStateOf<ControlApp?>(null) }
        var prompt by remember(request) { mutableStateOf(false) }
        var always by remember(request) { mutableStateOf(false) }
        val active = status.session
        val available = status.state != CoreState.Starting && when (action) {
            MoonveilVpnService.ACTION_START -> lastRequest != null && selected?.id == lastRequest?.profileId && active == null
            else -> active != null
        }
        fun execute(selection: StartRequest?) {
            when (action) {
                MoonveilVpnService.ACTION_START -> selection?.let(::start)
                MoonveilVpnService.ACTION_STOP -> context.startService(MoonveilVpnService.stopIntent(context))
                MoonveilVpnService.ACTION_RELOAD -> context.startService(MoonveilVpnService.reloadIntent(context))
            }
            dismiss()
        }
        LaunchedEffect(request) {
            val source = access.identify(request.packageName, request.uid)
            if (source != null && access.trusted(source)) {
                val selection = if (action == MoonveilVpnService.ACTION_START)
                    CoreSessionStore(context.moonveilDataStore).lastRequest.first() else null
                val current = RuntimeMonitor.status.value
                val ready = when (action) {
                    MoonveilVpnService.ACTION_START -> current.session == null && selection != null
                    else -> current.session != null
                }
                if (current.state != CoreState.Starting && ready) {
                    execute(selection)
                    return@LaunchedEffect
                }
            }
            caller = source
            prompt = true
        }
        if (prompt) AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.control_request)) },
            text = {
                val message = when {
                    status.state == CoreState.Starting -> stringResource(R.string.vpn_service_notification_text)
                    active != null -> stringResource(R.string.control_active, active.name)
                    lastRequest == null -> stringResource(R.string.control_no_profile)
                    action == MoonveilVpnService.ACTION_START -> stringResource(R.string.control_resume,
                        selected?.name.orEmpty(), stringResource(if (defaultTun) R.string.home_mode_vpn else R.string.home_mode_proxy))
                    else -> stringResource(R.string.home_stopped)
                }
                Column {
                    Text(message)
                    caller?.let { app ->
                        ListItem(
                            modifier = Modifier.toggleable(always, role = Role.Checkbox) { always = it },
                            supportingContent = { Text(app.packageName) },
                            trailingContent = { Checkbox(always, onCheckedChange = null) },
                        ) { Text(stringResource(R.string.control_always, app.label)) }
                    }
                }
            },
            confirmButton = {
                Button(enabled = available, onClick = {
                    if (always) caller?.let(access::allow)
                    execute(lastRequest)
                }) { Text(stringResource(control)) }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.profile_cancel)) } },
        )
    }

    configurations.draft?.let {
        ConfigTextEditor(it, configurations::closeEditor)
        return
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
                    onClick = { selectedDestination = destination },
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
        val sections = selectedDestination.tabs
        val current = when (selectedDestination) {
            MoonveilDestination.Config -> config
            MoonveilDestination.Tools -> tools
            else -> selectedDestination.labelRes
        }
        Column(Modifier.fillMaxSize().safeContentPadding()) {
            if (sections.isNotEmpty()) PrimaryScrollableTabRow(selectedTabIndex = sections.indexOf(current)) {
                for (label in sections) {
                    Tab(selected = label == current, onClick = {
                        if (selectedDestination == MoonveilDestination.Config) config = label else tools = label
                    }, text = { Text(stringResource(label)) })
                }
            }
            screens.SaveableStateProvider(current) {
                when (current) {
                    R.string.nav_home -> HomeScreen(
                        innerPadding = padding,
                        status = status,
                        documents = library.documents,
                        selected = selected,
                        tunEnabled = defaultTun,
                        onTunChange = preferences::setTunEnabled,
                        onSelect = { id ->
                            val active = status.session
                            if (active == null) sessionViewModel.choose(id)
                            else if (active.profileId != id) start(active.request.copy(profileId = id))
                        },
                        onConnect = { selected?.let { start(StartRequest(it.id, status.session?.tunEnabled ?: defaultTun)) } },
                        onConfigure = {
                            selectedDestination = MoonveilDestination.Config
                            config = R.string.nav_config_studio
                        },
                        onSubscribe = { addingSubscription = true },
                        onImport = {
                            importingFile = true
                            selectedDestination = MoonveilDestination.Config
                            config = R.string.nav_config_studio
                        },
                        onProxies = { selectedDestination = MoonveilDestination.Proxies },
                        onConnections = {
                            selectedDestination = MoonveilDestination.Tools
                            tools = R.string.nav_connections
                        },
                        onStop = { context.startService(MoonveilVpnService.stopIntent(context)) },
                        onReload = { context.startService(MoonveilVpnService.reloadIntent(context)) },
                        loading = loading,
                    )
                    R.string.nav_proxy -> ProxyScreen(padding) { selectedDestination = MoonveilDestination.Home }
                    R.string.nav_rules -> RulesScreen(padding)
                    R.string.nav_config_studio -> ConfigStudioScreen(padding, defaultTun,
                        importRequested = importingFile,
                        onImportHandled = { importingFile = false },
                        onSubscribe = { addingSubscription = true },
                        onImported = ::imported,
                    ) { start(StartRequest(it, defaultTun)) }
                    R.string.nav_subscriptions -> ProfilesScreen(padding, defaultTun, profiles, library.profiles,
                        onEdit = { configurations.edit(it) },
                        onImported = ::imported, onStart = ::start)
                    R.string.settings_access_title -> AppAccessScreen(padding)
                    R.string.nav_connections -> ConnectionsScreen(padding)
                    R.string.nav_providers -> ProviderScreen(padding)
                    R.string.nav_logs -> LogsScreen(padding)
                    R.string.nav_diagnostics -> DiagnosticsScreen(padding)
                    R.string.nav_settings -> SettingsScreen(padding, preferences)
                }
            }
        }
    }
}
