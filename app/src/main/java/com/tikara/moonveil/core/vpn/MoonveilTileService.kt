package com.tikara.moonveil.core.vpn

import android.net.VpnService
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.tikara.moonveil.core.model.CoreState
import com.tikara.moonveil.core.profile.moonveilDataStore
import com.tikara.moonveil.core.runtime.CoreSessionStore
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MoonveilTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sessions by lazy { CoreSessionStore(moonveilDataStore) }
    private var listening: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        listening?.cancel()
        listening = scope.launch {
            combine(RuntimeMonitor.status, sessions.lastRequest) { status, last ->
                when {
                    status.session != null -> Tile.STATE_ACTIVE
                    status.state == CoreState.Starting || last == null -> Tile.STATE_UNAVAILABLE
                    last.tunEnabled && VpnService.prepare(this@MoonveilTileService) != null -> Tile.STATE_UNAVAILABLE
                    else -> Tile.STATE_INACTIVE
                }
            }.collect { state ->
                qsTile?.let {
                    it.state = state
                    it.updateTile()
                }
            }
        }
    }

    override fun onClick() {
        if (RuntimeMonitor.status.value.session != null) {
            startService(MoonveilVpnService.stopIntent(this))
        } else {
            scope.launch {
                val last = sessions.lastRequest.first() ?: return@launch
                if (!last.tunEnabled || VpnService.prepare(this@MoonveilTileService) == null) {
                    startForegroundService(MoonveilVpnService.startIntent(this@MoonveilTileService, last))
                }
            }
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
