package com.tikara.moonveil.core.model

import java.util.UUID

data class Profile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val source: Source,
    val updateIntervalMinutes: Long = 0,
    val contentFile: String? = null,
) {
    sealed interface Source {
        data class File(val path: String) : Source

        data class Url(val value: String) : Source
    }
}
