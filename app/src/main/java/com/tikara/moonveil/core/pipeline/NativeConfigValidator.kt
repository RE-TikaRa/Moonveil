package com.tikara.moonveil.core.pipeline

import android.content.Context
import com.tikara.moonveil.core.engine.LibboxEnvironment
import com.tikara.moonveil.core.engine.command
import com.tikara.moonveil.core.engine.output
import com.tikara.moonveil.core.model.CoreType
import io.nekohasekai.libbox.Libbox
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class NativeConfigValidator(context: Context) {
    private val application = context.applicationContext
    private val libraries = File(application.applicationInfo.nativeLibraryDir)

    suspend fun validate(coreType: CoreType, configuration: File) = withContext(Dispatchers.IO) {
        val directory = requireNotNull(configuration.parentFile)
        try {
            when (coreType) {
                CoreType.Mihomo -> command(
                    libraries, coreType, directory, "-t", "-d", directory.absolutePath, "-f", configuration.absolutePath,
                ).output(seconds = 30)
                CoreType.Xray -> command(
                    libraries, coreType, directory, "run", "-test", "-config", configuration.absolutePath,
                ).output(seconds = 20)
                CoreType.SingBox -> {
                    LibboxEnvironment.setup(application)
                    Libbox.checkConfig(configuration.readText())
                }
            }
            Unit
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw IllegalArgumentException("${coreType.name} 配置校验失败 · ${error.message}", error)
        }
    }
}
