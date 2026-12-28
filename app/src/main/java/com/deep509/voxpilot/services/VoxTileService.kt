package com.deep509.voxpilot.services

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.deep509.voxpilot.R
import com.deep509.voxpilot.VoxPilotApp
import com.deep509.voxpilot.core.AgentPhase
import com.deep509.voxpilot.ui.VoiceCaptureActivity

/**
 * Quick Settings tile letting the user trigger VoxPilot voice capture from any screen
 * by pulling down the notification shade and tapping the tile.
 */
class VoxTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileState()
    }

    override fun onClick() {
        super.onClick()
        val app = application as? VoxPilotApp
        val phase = app?.orchestrator?.uiState?.value?.phase ?: AgentPhase.IDLE
        if (phase == AgentPhase.LISTENING || phase == AgentPhase.THINKING || phase == AgentPhase.ACTING) {
            app?.orchestrator?.cancelActiveTask()
            syncTileState()
            return
        }

        val launch = {
            val intent = Intent(this, VoiceCaptureActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pendingIntent = PendingIntent.getActivity(
                    this,
                    204,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                startActivityAndCollapse(pendingIntent)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }

        if (isLocked) {
            unlockAndRun(launch)
        } else {
            launch()
        }
    }

    private fun syncTileState() {
        val tile = qsTile ?: return
        val app = application as? VoxPilotApp
        val phase = app?.orchestrator?.uiState?.value?.phase ?: AgentPhase.IDLE
        tile.icon = Icon.createWithResource(this, R.drawable.ic_stat_vox)
        tile.label = getString(R.string.tile_label)
        tile.state = when (phase) {
            AgentPhase.LISTENING, AgentPhase.THINKING, AgentPhase.ACTING -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when (phase) {
                AgentPhase.LISTENING -> "Listening..."
                AgentPhase.THINKING -> "Thinking..."
                AgentPhase.ACTING -> "Running..."
                else -> "Tap to speak"
            }
        }
        tile.updateTile()
    }
}
