package com.tikara.moonveil.core.generator

import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigIssue
import com.tikara.moonveil.core.config.ConfigValidationResult
import com.tikara.moonveil.core.config.PlatformNetworkPolicy
import com.tikara.moonveil.core.model.CoreType
import java.io.File

data class GenerationContext(
    val artifactDirectory: File,
    val controllerAddress: String = "127.0.0.1:9090",
    val controllerSecret: String = "",
    val tunEnabled: Boolean = false,
    val platformPolicy: PlatformNetworkPolicy = PlatformNetworkPolicy(),
    val xrayApiAddress: String = controllerAddress,
    val resourceFiles: Map<String, File> = emptyMap(),
    val selections: Map<String, String> = emptyMap(),
    val mihomo: Map<String, String> = emptyMap(),
    val runtime: Boolean = false,
)

data class GeneratedCoreConfig(
    val coreType: CoreType,
    val mainFile: File,
    val files: List<File>,
    val revision: Long,
    val validation: ConfigValidationResult,
)

data class CoreCapability(
    val path: String,
    val level: SupportLevel,
    val reason: String? = null,
)

enum class SupportLevel { Full, Partial, Unsupported }

interface CoreConfigGenerator {
    val coreType: CoreType
    val capabilities: List<CoreCapability>

    fun validate(document: ConfigDocument, context: GenerationContext): ConfigValidationResult

    suspend fun generate(document: ConfigDocument, context: GenerationContext): GeneratedCoreConfig
}

class UnsupportedCapabilityException(
    val issues: List<ConfigIssue>,
) : IllegalArgumentException(
    issues.joinToString(separator = "; ") { "${it.path}: ${it.message}" },
)
