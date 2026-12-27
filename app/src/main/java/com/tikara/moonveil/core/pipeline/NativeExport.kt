package com.tikara.moonveil.core.pipeline

import com.tikara.moonveil.core.config.objects
import com.tikara.moonveil.core.generator.nativeText
import com.tikara.moonveil.core.model.CoreType
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject

internal fun exportNative(
    core: CoreType,
    configuration: File,
    resources: Map<String, File>,
    archive: Boolean,
    output: OutputStream,
) {
    val root = JSONObject(configuration.readText())
    val entries = mutableMapOf<String, File>()
    when (core) {
        CoreType.Mihomo -> {
            root.remove("secret")
            root.remove("external-controller")
            root.remove("external-controller-tls")
        }
        CoreType.Xray -> root.remove("api")
        CoreType.SingBox -> {
            root.optJSONObject("experimental")?.remove("clash_api")
            for (item in root.getJSONObject("route").objects("rule_set")) {
                if (item.getString("type") != "local") continue
                val id = item.getString("tag")
                val extension = if (item.getString("format") == "source") "json" else "srs"
                val path = "providers/$id.$extension"
                entries[path] = resources.getValue(id)
                item.put("path", path)
            }
        }
    }
    if (core != CoreType.SingBox) {
        for (file in resources.values) {
            entries[file.relativeTo(requireNotNull(configuration.parentFile)).invariantSeparatorsPath] = file
        }
    }
    val config = root.nativeText(core).encodeToByteArray()
    if (!archive) {
        require(entries.isEmpty()) { "配置依赖本地资源，请导出配置包" }
        output.write(config)
        return
    }
    ZipOutputStream(output.buffered()).use { zip ->
        zip.putNextEntry(ZipEntry(configuration.name))
        zip.write(config)
        zip.closeEntry()
        for ((path, file) in entries) {
            zip.putNextEntry(ZipEntry(path))
            file.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }
}
