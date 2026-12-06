package com.g2controller.ring

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile: re-introduce the saved ring (e.g. the Flipper) to the glasses in one tap. */
class FixRingTile : TileService() {
    override fun onStartListening() = show(Tile.STATE_INACTIVE, "Re-introduce")

    override fun onClick() {
        val mac = Prefs.ringMac(this)
        if (mac == null) return show(Tile.STATE_INACTIVE, "Set ring in app")
        show(Tile.STATE_ACTIVE, "Sending…")
        Glasses.introduce(this, mac) { r ->
            show(Tile.STATE_INACTIVE, when {
                r.ringConnected == true -> "Ring connected"
                r.error != null -> r.error
                else -> "Sent, ring not seen yet"
            })
        }
    }

    private fun show(state: Int, sub: String) {
        val t = qsTile ?: return
        t.state = state
        t.subtitle = sub
        t.updateTile()
    }
}
