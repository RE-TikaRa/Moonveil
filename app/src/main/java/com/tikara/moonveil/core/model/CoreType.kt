package com.tikara.moonveil.core.model

enum class CoreType(
    val directoryName: String,
    val configExtension: String,
    val executableName: String?,
) {
    Mihomo(
        directoryName = "mihomo",
        configExtension = "yaml",
        executableName = "libmihomo.so",
    ),
    Xray(
        directoryName = "xray",
        configExtension = "json",
        executableName = "libxray.so",
    ),
    SingBox(
        directoryName = "sing-box",
        configExtension = "json",
        executableName = null,
    ),
}
