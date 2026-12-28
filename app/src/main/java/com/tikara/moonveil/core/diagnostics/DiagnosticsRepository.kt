package com.tikara.moonveil.core.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.net.Uri
import com.tikara.moonveil.core.config.ConfigRepository
import com.tikara.moonveil.core.config.ConfigValidator
import com.tikara.moonveil.core.profile.moonveilDataStore
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.core.settings.AppSettingsStore
import com.tikara.moonveil.BuildConfig
import com.tikara.moonveil.core.model.CoreState
import com.tikara.moonveil.core.model.CoreType
import java.io.File
import com.tikara.moonveil.core.resource.ResourceRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class StartupHealth(val missing: List<String>, val crashTime: Long?, val reason: Int?) {
    val hasIssue get() = missing.isNotEmpty() || crashTime != null
}

internal fun Context.startupHealth(): StartupHealth {
    val folder = File(applicationInfo.nativeLibraryDir)
    val binaries = CoreType.entries.mapNotNull { it.executableName } +
        listOf("libmoonveil_core.so", "libmoonveil_jni.so", "libmoonveil_runtime.so", "libbox.so")
    val missing = binaries.filterNot { File(folder, it).canExecute() && File(folder, it).length() > 0 }
    val last = getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(packageName, 0, 0)
        .firstOrNull { it.processName == packageName }
        ?.takeIf { it.reason in setOf(
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR,
        ) }
    return StartupHealth(missing, last?.timestamp, last?.reason)
}

class DiagnosticsRepository(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val configRepository = ConfigRepository(appContext)
    private val settingsStore = AppSettingsStore(appContext.moonveilDataStore)

    suspend fun collect(): String = withContext(Dispatchers.IO) {
        val health = appContext.startupHealth()
        val library = configRepository.library.first()
        val documents = library.documents
        val settings = settingsStore.settings.first()
        val runtime = RuntimeMonitor.status.value
        val session = runtime.session
        val resources = ResourceRepository(appContext).resources.first()
        val network = appContext.getSystemService(android.net.ConnectivityManager::class.java)
        val link = network.getLinkProperties(network.activeNetwork)
        JSONObject()
            .put("missingLibraries", JSONArray(health.missing))
            .put("lastCrashTime", health.crashTime)
            .put("lastExitReason", health.reason)
            .put("operations", OperationReport.snapshot())
            .put("network", link?.let {
                JSONObject().put("interface", it.interfaceName)
                    .put("mtu", it.mtu)
                    .put("ipv4", it.linkAddresses.any { address -> address.address is java.net.Inet4Address })
                    .put("ipv6", it.linkAddresses.any { address -> address.address is java.net.Inet6Address })
                    .put("dnsServers", it.dnsServers.size)
                    .put("metered", network.isActiveNetworkMetered)
            } ?: JSONObject.NULL)
            .put("generatedAt", System.currentTimeMillis())
            .put("packageName", appContext.packageName)
            .put("versions", JSONObject().put("app", BuildConfig.VERSION_NAME)
                .put("mihomo", BuildConfig.MIHOMO_VERSION).put("xray", BuildConfig.XRAY_VERSION)
                .put("singBox", BuildConfig.SINGBOX_VERSION).put("api", android.os.Build.VERSION.SDK_INT))
            .put("status", runtime.state.javaClass.simpleName)
            .put("runtime", (runtime.state as? CoreState.Running)?.version)
            .put("error", runtime.error?.let(RuntimeLog::redact))
            .put("coreSession", session?.let {
                JSONObject()
                    .put("profile", documents.indexOfFirst { doc -> doc.id == it.profileId })
                    .put("coreType", it.coreType.name)
                    .put("tunEnabled", it.tunEnabled)
                    .put("revision", it.revision)
                    .put("startedAt", runtime.startedAt)
            } ?: JSONObject.NULL)
            .put("settings", JSONObject()
                .put("tunEnabled", settings.tunEnabled)
                .put("ipv6Enabled", settings.ipv6Enabled)
                .put("dnsEnabled", settings.dnsEnabled)
                .put("dnsMode", settings.dnsMode)
                .put("ipv4Enabled", settings.ipv4Enabled))
            .put("logs", JSONArray(RuntimeLog.entries.value.takeLast(100).map {
                JSONObject().put("time", it.timestamp).put("level", it.level).put("message", RuntimeLog.redact(it.message))
            }))
            .put("unreadableConfigurations", library.unreadable.size)
            .put("configurations", JSONArray(documents.map { document ->
                val validation = ConfigValidator.validate(document)
                JSONObject()
                    .put("targetCore", document.targetCore.name)
                    .put("revision", document.revision)
                    .put("valid", validation.isValid)
                    .put("issueCount", validation.issues.size)
                    .put("fields", JSONArray(validation.issues.take(20).map { RuntimeLog.redact(it.path) }))
            }))
            .put("resources", JSONArray(resources.map {
                JSONObject().put("kind", it.kind.name).put("format", it.type)
                    .put("lastUpdated", it.lastSuccessAt).put("failed", it.lastFailure != null)
                    .put("revision", it.sha256?.take(12))
            }))
            .toString(2)
    }

    suspend fun export(destination: Uri, report: String) = withContext(Dispatchers.IO) {
        val output = appContext.contentResolver.openOutputStream(destination)
            ?: error("无法写入诊断文件")
        output.use { it.write(report.toByteArray()) }
    }
}
