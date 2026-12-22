package com.ahoura.literec.service

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.ahoura.literec.ProjectionActivity

class RecorderTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val status = RecorderService.state.value.status
        if (status == RecorderStatus.RECORDING || status == RecorderStatus.PAUSED) {
            startService(Intent(this, RecorderService::class.java).apply {
                action = RecorderService.ACTION_STOP
            })
            refreshTile()
            return
        }

        val intent = Intent(this, ProjectionActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                android.app.PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    android.app.PendingIntent.FLAG_IMMUTABLE
                )
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val status = RecorderService.state.value.status
        val active = status == RecorderStatus.RECORDING || status == RecorderStatus.PAUSED
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (active) "Recording" else "Record"
        tile.updateTile()
    }
}
