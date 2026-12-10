package io.blackbox.srt.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Quick Settings Tile for one-tap start/stop from status bar or lockscreen shade.
 */
class BlackBoxTileService : TileService() {

    private var scope: CoroutineScope? = null
    private var collectorJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope = it }
        collectorJob = s.launch {
            BlackBoxService.isServiceRunning.collect { running ->
                syncTile(running)
            }
        }
    }

    override fun onStopListening() {
        collectorJob?.cancel()
        collectorJob = null
        scope?.cancel()
        scope = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        if (BlackBoxService.isServiceRunning.value) {
            BlackBoxService.stop(applicationContext)
            syncTile(false)
        } else {
            BlackBoxService.start(applicationContext)
            syncTile(true)
        }
    }

    private fun syncTile(running: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = if (running) "Syncing" else "Idle"
        tile.updateTile()
    }
}
