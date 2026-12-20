package com.tikara.moonveil.core.model

sealed interface CoreState {
    data object Stopped : CoreState

    data object Starting : CoreState

    data class Running(
        val version: String,
    ) : CoreState

    data class Failed(
        val message: String,
    ) : CoreState
}
