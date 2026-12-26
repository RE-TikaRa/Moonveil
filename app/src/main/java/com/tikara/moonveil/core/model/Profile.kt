package com.tikara.moonveil.core.model

import java.util.UUID

data class Profile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val source: Source,
    val coreType: CoreType = CoreType.Mihomo,
    val updateIntervalMinutes: Long = 0,
    val snapshotId: String? = null,
    val lastUpdatedAt: Long? = null,
    val userAgent: String = "",
    val throughProxy: Boolean = false,
) {
    sealed interface Source {
        data class File(val path: String) : Source

        data class Url(val value: String) : Source
    }
}
