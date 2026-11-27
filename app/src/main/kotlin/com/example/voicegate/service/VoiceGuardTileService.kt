package com.example.voicegate.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class VoiceGuardTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        val running = VoiceGuardService.state.value.isRunning
        if (running) {
            VoiceGuardService.stop(this)
        } else {
            VoiceGuardService.start(this)
        }
        updateTileState()
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        val running = VoiceGuardService.state.value.isRunning
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (running) "AegisVoice On" else "AegisVoice Off"
        tile.updateTile()
    }
}
