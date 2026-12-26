package com.tikara.moonveil.core.engine

import com.tikara.moonveil.core.model.CoreType
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

internal fun command(
    libraries: File,
    type: CoreType,
    directory: File,
    vararg args: String,
): ProcessBuilder {
    val executable = File(libraries, requireNotNull(type.executableName))
    check(executable.isFile && executable.canExecute()) { "无法执行 ${type.name} · ${executable.name}" }
    return ProcessBuilder(executable.absolutePath, *args)
        .directory(directory)
        .redirectErrorStream(true)
        .apply {
            if (type == CoreType.Xray) environment()["XRAY_LOCATION_ASSET"] = directory.absolutePath
        }
}

internal suspend fun ProcessBuilder.output(seconds: Long = 8, maxBytes: Int = 1024 * 1024): String =
    runInterruptible(Dispatchers.IO) {
        val process = start()
        val bytes = java.io.ByteArrayOutputStream()
        val reader = thread(isDaemon = true, name = "Core command output") {
            try {
                process.inputStream.use { input ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count == -1) break
                        val remaining = maxBytes - bytes.size()
                        if (remaining > 0) bytes.write(buffer, 0, minOf(remaining, count))
                    }
                }
            } catch (error: IOException) {
                if (process.isAlive) process.destroyForcibly()
            }
        }
        try {
            process.outputStream.close()
            if (!process.waitFor(seconds, TimeUnit.SECONDS)) throw IOException("核心响应超时")
            reader.join()
            val result = bytes.toString(Charsets.UTF_8.name()).trim()
            if (process.exitValue() != 0) {
                throw IOException(result.takeLast(2048).ifEmpty { "核心退出，状态码 ${process.exitValue()}" })
            }
            result
        } finally {
            if (process.isAlive) process.destroyForcibly()
            process.inputStream.close()
        }
    }
