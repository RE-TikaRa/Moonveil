package com.tikara.moonveil.core.runtime

import com.tikara.moonveil.core.model.CoreState
import com.tikara.moonveil.core.model.CoreStatistics
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.model.LogEntry
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

data class RuntimeStatus(
    val state: CoreState = CoreState.Stopped,
    val session: CoreSession? = null,
    val startedAt: Long? = null,
    val error: String? = null,
)

internal sealed interface RuntimeUpdate {
    data object Overrides : RuntimeUpdate
    data class Profile(val id: String, val revision: Long, val previous: CoreSession? = null) : RuntimeUpdate
    data class Resource(val id: String) : RuntimeUpdate
    class Restore(val previous: CoreSession, val revision: Long?) : RuntimeUpdate {
        val result = CompletableDeferred<Unit>()

        suspend fun apply(active: CoreSession?, switch: suspend (Long?) -> Unit) {
            if (!result.isActive) return
            if (previous !== active) {
                result.completeExceptionally(IllegalStateException("运行中的配置已改变"))
                return
            }
            try {
                switch(revision)
                result.complete(Unit)
            } catch (error: Exception) {
                result.completeExceptionally(IllegalStateException(error.message, error))
                throw error
            }
        }
    }

    fun revisionFor(session: CoreSession): Long? = when (this) {
        Overrides -> session.revision.takeIf { session.coreType == CoreType.Mihomo }
        is Profile -> revision.takeIf {
            if (previous != null) session === previous else session.profileId == id && it > session.revision
        }
        is Resource -> session.revision.takeIf { id in session.resourceIds }
        is Restore -> revision.takeIf { previous === session }
    }
}

internal data class TrafficSample(
    val totals: CoreStatistics,
    val at: Long,
    val uploadRate: Long? = null,
    val downloadRate: Long? = null,
) {
    fun next(current: CoreStatistics, now: Long): TrafficSample {
        val elapsed = now - at
        if (elapsed <= 0 || current.upload < totals.upload || current.download < totals.download) {
            return TrafficSample(current, now)
        }
        return TrafficSample(current, now, (current.upload - totals.upload) * 1000 / elapsed,
            (current.download - totals.download) * 1000 / elapsed)
    }
}

object RuntimeMonitor {
    internal val traffic = MutableStateFlow<TrafficSample?>(null)
    internal val updates = MutableSharedFlow<RuntimeUpdate>()
    private val current = MutableStateFlow(RuntimeStatus())
    val status = current.asStateFlow()

    fun publish(value: RuntimeStatus) {
        if (current.value.session !== value.session) traffic.value = null
        current.value = value
    }
}

object RuntimeLog {
    private const val MAX_ENTRIES = 500
    private val history = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries = history.asStateFlow()
    private var journal: File? = null

    private val endpoint = Regex("""(?i)\b[a-z][\w+.-]*://\S+""")
    private val secret = Regex("""(?i)\b(authorization|(?:controller[-_]?)?secret|(?:webdav[-_]?)?password|passwd|pass|(?:access[-_]?)?token|uuid|credential|private[-_]?key|pre[-_]?shared[-_]?key|secret[-_]?key|api[-_]?key|cookie|headers?)["']?\s*[:=]\s*[^\r\n]+""")
    private val identity = Regex("""(?i)\bAGE-SECRET-KEY-[a-z0-9-]+""")
    private val privatePath = Regex("""/data/(?:user(?:_de)?/\d+|data)/[^\s"'<>]+""")
    private val identifier = Regex("""(?i)\b[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\b""")

    fun redact(text: String): String = text.take(2048)
        .replace(endpoint, "[URL]")
        .replace(secret) { "${it.groupValues[1]}=[…]" }
        .replace(identity, "[…]")
        .replace(privatePath, "[路径]")
        .replace(identifier, "[ID]")

    private val capture = MutableStateFlow<File?>(null)
    val recording = capture.asStateFlow()

    @Synchronized
    fun startRecording(cache: File) {
        if (capture.value != null) return
        val directory = File(cache, "logs").apply { mkdirs() }
        capture.value = File.createTempFile("capture-", ".jsonl", directory)
    }

    @Synchronized
    fun stopRecording() {
        capture.value = null
    }

    fun recordings(cache: File) = File(cache, "logs").listFiles().orEmpty()
        .filter { it.isFile && it.extension == "jsonl" && it != capture.value }
        .sortedByDescending { it.lastModified() }

    fun read(file: File): List<LogEntry> = file.useLines { lines ->
        lines.mapNotNull { line ->
            runCatching {
                val item = JSONObject(line)
                LogEntry(item.getString("level"), redact(item.getString("message")), item.getLong("time"))
            }.getOrNull()
        }.toList()
    }

    @Synchronized
    fun open(directory: File) {
        if (journal != null) return
        val file = File(directory, "runtime.jsonl")
        journal = file
        if (!file.isFile) return
        try {
            history.value = (read(file) + history.value).takeLast(MAX_ENTRIES)
        } catch (error: java.io.IOException) {
            android.util.Log.w("Moonveil", "Log journal unavailable", error)
        }
    }

    @Synchronized
    fun append(level: String, message: String) {
        val entry = LogEntry(level.lowercase(), redact(message))
        history.value = (history.value + entry).takeLast(MAX_ENTRIES)
        capture.value?.let { output ->
            try {
                output.appendText(serialize(entry))
            } catch (error: java.io.IOException) {
                stopRecording()
                val failure = LogEntry("error", redact(error.message.orEmpty()))
                history.value = (history.value + failure).takeLast(MAX_ENTRIES)
            }
        }
        val file = journal ?: return
        try {
            if (file.length() > 1024 * 1024) {
                file.bufferedWriter().use { output ->
                    history.value.takeLast(200).forEach { output.write(serialize(it)) }
                }
            } else {
                file.appendText(serialize(entry))
            }
        } catch (error: java.io.IOException) {
            android.util.Log.w("Moonveil", "Log journal unavailable", error)
        }
    }

    private fun serialize(entry: LogEntry): String = JSONObject()
        .put("level", entry.level)
        .put("message", entry.message)
        .put("time", entry.timestamp)
        .toString() + "\n"

    @Synchronized
    fun clear() {
        journal?.takeIf(File::exists)?.let { if (!it.delete()) throw java.io.IOException("无法清空运行日志") }
        history.value = emptyList()
    }
}
