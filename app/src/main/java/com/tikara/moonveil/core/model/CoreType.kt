package com.tikara.moonveil.core.model

enum class CoreType(
    val directoryName: String,
    val configExtension: String,
    val executableName: String?,
    val supportsTun: Boolean,
) {
    Mihomo(
        directoryName = "mihomo",
        configExtension = "yaml",
        executableName = "libmihomo.so",
        supportsTun = true,
    ),
    Xray(
        directoryName = "xray",
        configExtension = "json",
        executableName = "libxray.so",
        supportsTun = true,
    ),
    SingBox(
        directoryName = "sing-box",
        configExtension = "json",
        executableName = null,
        supportsTun = true,
    ),
}
