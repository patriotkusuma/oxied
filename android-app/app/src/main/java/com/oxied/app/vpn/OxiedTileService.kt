package com.oxied.app.vpn

import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.oxied.app.MainActivity

class OxiedTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        val isRunning = OxiedVpnState.isRunning.value
        if (isRunning) {
            val stopIntent = Intent(this, OxiedDnsVpnService::class.java).apply {
                action = OxiedDnsVpnService.ACTION_STOP
            }
            startService(stopIntent)
            qsTile?.state = Tile.STATE_INACTIVE
            qsTile?.updateTile()
        } else {
            val prep = VpnService.prepare(this)
            if (prep != null) {
                val appIntent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivityAndCollapse(appIntent)
            } else {
                val startIntent = Intent(this, OxiedDnsVpnService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(startIntent)
                } else {
                    startService(startIntent)
                }
                qsTile?.state = Tile.STATE_ACTIVE
                qsTile?.updateTile()
            }
        }
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        val running = OxiedVpnState.isRunning.value
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Oxied Shield"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (running) {
                "${OxiedVpnState.blockedCount.value} diblokir"
            } else {
                "Nonaktif"
            }
        }
        tile.updateTile()
    }
}
