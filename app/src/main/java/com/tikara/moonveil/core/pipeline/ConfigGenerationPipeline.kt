package com.tikara.moonveil.core.pipeline

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import com.tikara.moonveil.R
import com.tikara.moonveil.core.access.AccessMode
import com.tikara.moonveil.core.access.AppAccessSettings
import com.tikara.moonveil.core.access.AppAccessStore
import com.tikara.moonveil.core.config.ConfigCodec
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigRepository
import com.tikara.moonveil.core.config.ConfigValidator
import com.tikara.moonveil.core.config.DnsServer
import com.tikara.moonveil.core.config.GroupType
import com.tikara.moonveil.core.config.OutboundDefinition
import com.tikara.moonveil.core.config.MergeStage
import com.tikara.moonveil.core.config.PlatformNetworkPolicy
import com.tikara.moonveil.core.config.RawConfigImporter
import com.tikara.moonveil.core.config.ScriptDefinition
import com.tikara.moonveil.core.config.ScriptStage
import com.tikara.moonveil.core.config.parseNativeConfig
import com.tikara.moonveil.core.config.objects
import com.tikara.moonveil.core.config.string
import com.tikara.moonveil.core.config.values
import com.tikara.moonveil.core.diagnostics.OperationReport
import com.tikara.moonveil.core.generator.CompiledGraph
import com.tikara.moonveil.core.generator.CoreGeneratorFactory
import com.tikara.moonveil.core.generator.GenerationContext
import com.tikara.moonveil.core.generator.arrayAt
import com.tikara.moonveil.core.generator.nativeText
import com.tikara.moonveil.core.generator.objectAt
import com.tikara.moonveil.core.generator.prepareMihomo
import com.tikara.moonveil.core.generator.prepareSingBox
import com.tikara.moonveil.core.generator.prepareXray
import com.tikara.moonveil.core.generator.controllerClientAddress
import com.tikara.moonveil.core.generator.dnsSummary
import com.tikara.moonveil.core.generator.tag
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.model.GroupHealthCheck
import com.tikara.moonveil.core.profile.moonveilDataStore
import com.tikara.moonveil.core.profile.openSubscription
import com.tikara.moonveil.core.resource.ResourceKind
import com.tikara.moonveil.core.resource.localGeo
import com.tikara.moonveil.core.resource.ResourceRepository
import com.tikara.moonveil.core.runtime.CoreSession
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.core.runtime.StartRequest
import com.tikara.moonveil.core.runtime.localProxies
import com.tikara.moonveil.core.settings.AppSettings
import com.tikara.moonveil.core.settings.AppSettingsStore
import java.io.File
import java.io.IOException
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal fun PlatformNetworkPolicy.forSession(
    tun: Boolean,
    access: AppAccessSettings,
    settings: AppSettings,
    packageName: String,
    protectedSockets: Boolean = false,
): PlatformNetworkPolicy {
    if (!tun) return this
    val allowed = when (access.mode) {
        AccessMode.All -> allowedApplications
        AccessMode.AllowList -> access.packages
        AccessMode.DenyList -> emptySet()
    }
    val denied = when (access.mode) {
        AccessMode.All -> disallowedApplications
        AccessMode.AllowList -> emptySet()
        AccessMode.DenyList -> access.packages
    }
    val useAllowList = access.mode == AccessMode.AllowList || allowed.isNotEmpty()
    val clients = allowed - packageName
    require(!useAllowList || clients.isNotEmpty()) { "允许列表中没有可代理的应用" }
    return copy(
        allowedApplications = if (useAllowList && protectedSockets) clients + packageName else clients,
        disallowedApplications = if (useAllowList) denied else if (protectedSockets) denied - packageName else denied + packageName,
        ipv4Enabled = ipv4Enabled && settings.ipv4Enabled,
        ipv6Enabled = ipv6Enabled && settings.ipv6Enabled,
        localNetworkBypass = localNetworkBypass || settings.bypassLan,
        tunStack = if (protectedSockets) settings.tunStack else "gvisor",
        dnsHijacking = settings.dnsHijacking,
        allowBypass = settings.allowBypass,
        systemProxy = settings.systemProxy,
    )
}

class ConfigGenerationPipeline(context: Context) {
    private val app = context.applicationContext
    private val repository = ConfigRepository(app)
    private val artifacts = File(app.noBackupFilesDir, "artifacts")
    private val nativeValidator = NativeConfigValidator(app)
    private val scripts = QuickJsScriptEngine()

    private suspend fun transform(document: ConfigDocument, input: JSONObject, settings: AppSettings, native: Boolean): JSONObject {
        var current = input
        val context = ScriptExecutionContext(document.id, document.name, document.targetCore.name,
            resources = document.providers.associate { it.id to it.name } + document.geoResources.associate { it.id to it.name })
        fun merge(raw: String) {
            ConfigCodec.checkJsonDepth(raw)
            current = JsonMergePatch.apply(current, JSONObject(raw))
        }
        suspend fun execute(script: ScriptDefinition) {
            val (result, timing) = scripts.transform(current.toString(), script, context)
            ConfigCodec.checkJsonDepth(result)
            if (!native) {
                val output = ConfigCodec.decode(result)
                document.requireSameIdentity(output)
                ConfigValidator.validate(output).requireValid()
            }
            current = JSONObject(result)
            RuntimeLog.append("debug", "${script.stage} · ${script.name} · ${timing.elapsedMillis} ms · ${timing.outputBytes} B")
        }
        for (stage in MergeStage.entries) {
            if (stage == MergeStage.Global && settings.globalMerge.isNotBlank()) merge(settings.globalMerge)
            document.merges.filter { it.enabled && it.stage == stage }.forEach { merge(it.patchJson) }
            if (stage == MergeStage.Global && settings.globalScript.isNotBlank()) {
                execute(ScriptDefinition("global", "全局脚本", ScriptStage.Global, settings.globalScript))
            }
            document.scripts.filter { it.enabled && it.stage.name == stage.name }.forEach { execute(it) }
        }
        return current
    }

    suspend fun normalize(document: ConfigDocument): ConfigDocument = withContext(Dispatchers.IO) {
        require(document.files.isEmpty()) { "编排副本无法保留关联文件" }
        val input = parseNativeConfig(repository.raw(document), document.targetCore)
        // Materialize document transforms against their native schema. App settings apply when the graph runs.
        val native = transform(document, input, AppSettings(), native = true)
        RawConfigImporter().import(native, document.targetCore, app.getString(R.string.editor_copy_name, document.name))
            .copy(platformPolicy = document.platformPolicy, geoResources = document.geoResources)
    }

    suspend fun validateNative(document: ConfigDocument, raw: String?, tun: Boolean = false) = withContext(Dispatchers.IO) {
        val directory = Files.createTempDirectory(app.cacheDir.toPath(), "validate-").toFile()
        try {
            build(document, raw, tun, directory)
            Unit
        } finally {
            directory.deleteRecursively()
        }
    }

    suspend fun export(request: StartRequest, destination: Uri, archive: Boolean) = withContext(Dispatchers.IO) {
        val document = requireNotNull(repository.find(request.profileId)) { "找不到要导出的配置" }
        require(document.nativeSnapshotId == null && document.source == null) { "请先转换为编排配置" }
        val directory = Files.createTempDirectory(app.cacheDir.toPath(), "export-").toFile()
        try {
            val artifact = build(document, null, request.tunEnabled, directory, exporting = true)
            val stream = requireNotNull(app.contentResolver.openOutputStream(destination, "wt")) { "无法写入导出文件" }
            stream.use {
                exportNative(document.targetCore, File(artifact.session.configurationPath), artifact.resources, archive, it)
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    suspend fun generate(
        request: StartRequest,
        selections: Map<String, String>,
        revision: Long? = null,
    ): CoreSession = withContext(Dispatchers.IO) {
        val document = requireNotNull(repository.find(request.profileId)) { "找不到要启动的配置" }
        require(revision == null || revision == document.revision) { "配置已有新版本，请手动重载" }
        val raw = document.nativeSnapshotId?.let { repository.raw(document) }
        require(document.source == null || raw != null) { "请先更新订阅" }
        artifacts.mkdirs()
        val staging = Files.createTempDirectory(artifacts.toPath(), "staging-").toFile()
        try {
            val session = build(document, raw, request.tunEnabled, staging, selections).session
            val active = File(artifacts, "${document.id}-${document.revision}-${staging.name.removePrefix("staging-")}")
            Files.move(staging.toPath(), active.toPath(), StandardCopyOption.ATOMIC_MOVE)
            session.copy(configurationPath = File(active, File(session.configurationPath).name).absolutePath)
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    internal fun release(session: CoreSession) {
        val directory = requireNotNull(File(session.configurationPath).parentFile)
        require(directory.parentFile == artifacts && directory.name.startsWith("${session.profileId}-${session.revision}-"))
        if (!directory.deleteRecursively()) RuntimeLog.append("warning", "无法移除已结束的运行配置")
    }

    private data class Artifact(val session: CoreSession, val resources: Map<String, File>)

    private suspend fun build(
        original: ConfigDocument,
        raw: String?,
        tun: Boolean,
        directory: File,
        selections: Map<String, String>? = null,
        exporting: Boolean = false,
    ): Artifact = OperationReport.record(if (selections == null) "validation" else "generation") { report ->
        report.data.put("core", original.targetCore.name).put("revision", original.revision)
            .put("tun", tun).put("native", raw != null)
        report.stage = "settings"
        val settings = AppSettingsStore(app.moonveilDataStore).settings.first()
        val access = AppAccessStore(app.moonveilDataStore).settings.first()
        report.stage = "decode"
        val input = if (raw != null) parseNativeConfig(raw, original.targetCore) else JSONObject(ConfigCodec.encode(original))
        report.stage = "transform"
        val payload = transform(original, input, settings, raw != null)
        val processed = if (raw != null) original else ConfigCodec.decode(payload.toString()).also(original::requireSameIdentity)
        report.stage = "policy"
        val effective = processed.platformPolicy.forSession(tun, access, settings, app.packageName,
            protectedSockets = processed.targetCore == CoreType.Mihomo)
        val dns = processed.dns
        val dnsDefaults = if (settings.dnsEnabled) settings.dnsNameserver else AppSettings().dnsNameserver
        val nameservers = dnsDefaults.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        val useDefaults = dns.servers.isEmpty() && (settings.dnsEnabled || tun)
        val document = processed.copy(
            platformPolicy = effective,
            dns = if (!useDefaults) dns else dns.copy(
                servers = nameservers.map { DnsServer(name = it, address = it) },
                fakeIpEnabled = dns.fakeIpEnabled || (settings.dnsEnabled && settings.dnsMode == "fake-ip"),
            ),
        )
        report.stage = "model"
        ConfigValidator.validate(document).requireValid()
        val selectors = if (raw == null && document.targetCore == CoreType.Xray) {
            document.outbounds.filterIsInstance<OutboundDefinition.Group>()
                .filter { it.type == GroupType.Selector && it.memberOutboundIds.isNotEmpty() }
                .associate { it.id to it.memberOutboundIds }
        } else emptyMap()
        val initial = if (selections == null) emptyMap() else selectors.mapValues { (id, members) ->
            selections[id]?.takeIf { it in members } ?: members.first()
        }
        report.stage = "resources"
        val core = document.targetCore
        val options = if (core == CoreType.Mihomo) settings.mihomo else emptyMap()
        val context = GenerationContext(
            artifactDirectory = directory,
            controllerAddress = settings.localController(),
            controllerSecret = settings.controllerSecret.ifEmpty { UUID.randomUUID().toString() },
            tunEnabled = tun,
            platformPolicy = effective,
            xrayApiAddress = File(app.cacheDir, "api-${directory.name}.sock").absolutePath,
            resourceFiles = resourceFiles(document, directory, !exporting && core == CoreType.Mihomo),
            selections = initial,
            mihomo = options,
            runtime = selections != null,
        )
        report.data.put("resources", context.resourceFiles.size)
        report.stage = "compile"
        val file = if (raw == null) {
            CoreGeneratorFactory().create(core).generate(document, context).mainFile
        } else {
            val config = prepareNative(payload, document, context, settings)
            File(directory, "config.${core.configExtension}").apply { writeText(config.nativeText(core)) }
        }
        report.stage = "nativeCheck"
        val config = JSONObject(file.readText())
        if (core == CoreType.Mihomo && !exporting) installGeo(config, directory)
        nativeValidator.validate(core, file)
        report.stage = "session"
        val labels = buildMap {
            if (core == CoreType.Xray && raw == null) {
                document.outbounds.forEach { put(it.id, it.name) }
                com.tikara.moonveil.core.generator.compileRoutes(document.routeRules).forEach { put(it.id, it.name) }
            }
        }
        if (raw != null && core == CoreType.Mihomo) {
            report.stage = "providers"
            val count = prepareProviders(config, document, directory, context.runtime)
            if (count > 0 && context.runtime) file.writeText(config.nativeText(core))
            report.data.put("remoteProviders", count)
        }
        val address = if (core == CoreType.Mihomo) config.getString("external-controller").controllerClientAddress() else context.controllerAddress
        val secret = if (core == CoreType.Mihomo) config.getString("secret") else context.controllerSecret
        val identity = document.source?.identity?.takeIf { core == CoreType.Mihomo && config.has("proxy-providers") }
        val session = CoreSession(StartRequest(original.id, tun), file.absolutePath, core, document.revision,
            document.name, effective, address, secret, labels, localProxies(config, core),
            outboundIds = document.outbounds.associate { it.tag(core) to it.id }, selectors = selectors,
            resourceIds = context.resourceFiles.keys, defaultMode = config.optString("mode", "rule"),
            dns = if (core == CoreType.Mihomo) config.dnsSummary() else null,
            subtitlePattern = config.optJSONObject("clash-for-android")?.string("ui-subtitle-pattern")?.let {
                try {
                    Regex(it, RegexOption.IGNORE_CASE)
                } catch (error: java.util.regex.PatternSyntaxException) {
                    throw IllegalArgumentException("clash-for-android.ui-subtitle-pattern · ${error.description}")
                }
            },
            healthChecks = healthChecks(config),
            providerIdentity = identity?.let { uri -> { repository.openFile(uri.toUri()).use { it.readBytes() } } })
        Artifact(session, context.resourceFiles)
    }

    private fun healthChecks(config: JSONObject): Map<String, GroupHealthCheck> {
        fun JSONObject?.timeout() = this?.optInt("timeout")?.takeIf { it > 0 } ?: 5000
        val providers = config.optJSONObject("proxy-providers") ?: JSONObject()
        val timeouts = providers.keys().asSequence().sorted().associateWith {
            providers.getJSONObject(it).optJSONObject("health-check").timeout()
        }
        return config.objects("proxy-groups").associate { group ->
            val use = if (group.optBoolean("include-all") || group.optBoolean("include-all-providers")) timeouts
                else group.values("use").associateWith { timeouts.getValue(it) }
            group.getString("name") to GroupHealthCheck(group.string("url"), group.string("expected-status"), group.timeout(), use)
        }
    }

    private fun installGeo(config: JSONObject, directory: File) {
        val existing = directory.listFiles().orEmpty().map { it.name.lowercase() }.toSet()
        fun install(asset: String, name: String = asset) {
            if (name.lowercase() in existing) return
            app.assets.open("geo/$asset").use { input ->
                File(directory, name).outputStream().use { output -> input.copyTo(output, 65536) }
            }
        }
        if (config.optBoolean("geodata-mode")) {
            install("geoip.dat")
        } else if ("country.mmdb" !in existing && "geoip.db" !in existing) {
            install("geoip.metadb")
        }
        install("geosite.dat")
        install("GeoLite2-ASN.mmdb", "ASN.mmdb")
        val rules = config.optJSONObject("rule-providers")
        if (rules != null && rules.keys().asSequence().any { rules.getJSONObject(it).string("path-in-bundle") != null }) {
            install("BundleMRS.7z")
        }
    }

    // Validate the original paths before binding remote providers to app-owned cache files.
    private fun prepareProviders(config: JSONObject, document: ConfigDocument, directory: File, running: Boolean): Int {
        val cache = repository.providerDirectory(document.id)
        var count = 0
        for (section in listOf("proxy-providers", "rule-providers")) {
            val providers = config.optJSONObject(section) ?: continue
            for (name in providers.keys()) {
                val provider = providers.getJSONObject(name)
                if (provider.optString("type") != "http") continue
                val path = provider.optString("path").removePrefix("./")
                val snapshot = document.files[path]
                val key = listOf(section, name, provider.getString("url"), provider.optString("header"), snapshot)
                val hash = MessageDigest.getInstance("SHA-256").digest(org.json.JSONArray(key).toString().encodeToByteArray())
                val target = File(cache, hash.toHexString())
                count++
                if (running) provider.put("path", target.absolutePath)
                if (target.isFile) continue
                if (snapshot != null) {
                    File(directory, path).copyTo(target)
                } else if (!running && document.source != null && provider.optString("proxy").isEmpty() &&
                    provider.optString("path-in-bundle").isEmpty()) {
                    try {
                        downloadProvider(provider, target, document.source.throughProxy)
                    } catch (error: IOException) {
                        throw IOException("下载资源失败 · $name · ${error.message}", error)
                    }
                }
            }
        }
        return count
    }

    private fun downloadProvider(provider: JSONObject, target: File, throughProxy: Boolean) {
        val connection = openSubscription(URL(provider.getString("url")), throughProxy)
        val headers = provider.optJSONObject("header")
        val limit = provider.optLong("size-limit")
        val temporary = File.createTempFile("provider-", ".tmp", app.cacheDir)
        try {
            if (headers != null) for (name in headers.keys()) {
                headers.values(name).forEach { connection.addRequestProperty(name, it) }
            }
            if (connection.responseCode !in 200..299) throw IOException("HTTP ${connection.responseCode}")
            connection.inputStream.use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var bytes = 0L
                    while (true) {
                        val size = input.read(buffer)
                        if (size < 0) break
                        bytes += size
                        if (limit > 0 && bytes > limit) throw IOException("超过资源大小限制")
                        output.write(buffer, 0, size)
                    }
                    if (bytes == 0L) throw IOException("资源文件为空")
                }
            }
            target.parentFile?.mkdirs()
            if (!target.exists()) Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            connection.disconnect()
            temporary.delete()
        }
    }

    private fun prepareNative(
        root: JSONObject,
        document: ConfigDocument,
        context: GenerationContext,
        settings: AppSettings,
    ): JSONObject {
        val core = document.targetCore
        val inbounds = root.optJSONArray("inbounds")
        val entries = List(inbounds?.length() ?: 0) { requireNotNull(inbounds).getJSONObject(it) }
        val kind = if (core == CoreType.Xray) "protocol" else "type"
        val tunnels = entries.filter { it.optString(kind) == "tun" }
        require(tunnels.size <= 1) { "只能建立一个 Android VPN 接口" }
        val tunName = tunnels.singleOrNull()?.optString("tag")?.ifBlank { null } ?: "moonveil-tun"
        if (core == CoreType.SingBox && !context.tunEnabled && entries.all { it in tunnels }) {
            root.arrayAt("inbounds").put(JSONObject().put("type", "mixed").put("listen", "127.0.0.1").put("listen_port", 7890))
        }
        if (settings.dnsEnabled || (core != CoreType.Mihomo && context.tunEnabled && !root.has("dns"))) {
            val defaults = ConfigDocument(name = document.name, targetCore = core, dns = document.dns, platformPolicy = context.platformPolicy)
            val generator = CoreGeneratorFactory().create(core)
            generator.validate(defaults, context).requireValid()
            val generated = generator.encode(CompiledGraph(defaults, context.copy(mihomo = emptyMap())))
            root.put("dns", generated.optJSONObject("dns"))
            if (core == CoreType.SingBox) {
                root.objectAt("route").put("default_domain_resolver", generated.getJSONObject("route").getString("default_domain_resolver"))
            }
        }
        return when (core) {
            CoreType.Mihomo -> {
                require(!root.has("outbounds") && !root.has("routing")) { "所选文件不是 Mihomo 配置" }
                val geoIp = document.geoResources.firstOrNull { it.fileName in setOf("geoip.dat", "country.mmdb") }
                root.put("geodata-mode", if (geoIp == null) root.optBoolean("geodata-mode") else geoIp.fileName == "geoip.dat")
                prepareMihomo(root, context, native = true)
            }
            CoreType.Xray -> prepareXray(root, context, tunName)
            CoreType.SingBox -> prepareSingBox(root, context, tunName)
        }
    }

    private suspend fun resourceFiles(document: ConfigDocument, directory: File, useLocalGeo: Boolean): Map<String, File> {
        for ((name, snapshot) in document.files) {
            repository.snapshotFile(document, snapshot).copyTo(File(directory, name))
        }
        if (!useLocalGeo && document.providers.isEmpty() && document.geoResources.isEmpty()) return emptyMap()
        val resources = ResourceRepository(app).resources.first().associateBy { it.id }
        val files = mutableMapOf<String, File>()
        for (provider in document.providers) {
            val resource = resources[provider.id] ?: continue
            val file = resource.localPath?.let { File(app.filesDir, it) } ?: error("请先下载 ${provider.name}")
            require(file.isFile && resource.url == provider.url) { "资源与配置不匹配 · ${provider.name}" }
            files[provider.id] = if (document.targetCore == CoreType.Mihomo) {
                file.copyTo(File(directory, "providers/${provider.id}.${provider.format}"))
            } else file
        }
        for (geo in document.geoResources) {
            val resource = requireNotNull(resources[geo.id]) { "找不到资源 · ${geo.name}" }
            require(resource.kind == ResourceKind.Geo &&
                resource.url == geo.url && resource.type.equals(geo.type, true)
            ) { "资源与配置不匹配 · ${geo.name}" }
            val name = requireNotNull(geo.fileName)
            val file = File(app.filesDir, requireNotNull(resource.localPath) { "请先下载 ${geo.name}" })
            files[geo.id] = file.copyTo(File(directory, name))
        }
        if (useLocalGeo) {
            for (resource in resources.values.filter { it.localGeo }) {
                val target = File(directory, resource.type)
                if (!target.exists()) files[resource.id] = File(app.filesDir, requireNotNull(resource.localPath)).copyTo(target)
            }
        }
        return files
    }
}
