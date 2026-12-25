package com.trolyai.app

import android.content.Context
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class ToggleTile : TileService() {
    override fun onStartListening() { refresh() }

    override fun onClick() {
        val p = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        p.edit().putBoolean("hidden", !p.getBoolean("hidden", false)).apply()
        refresh()
    }

    private fun refresh() {
        val t = qsTile ?: return
        val hidden = getSharedPreferences("cfg", Context.MODE_PRIVATE).getBoolean("hidden", false)
        t.state = if (hidden) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
        t.label = "Nút AI"
        t.icon = Icon.createWithResource(this, android.R.drawable.ic_menu_view)
        t.updateTile()
    }
}
