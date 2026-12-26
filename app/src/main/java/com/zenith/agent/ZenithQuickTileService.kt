package com.zenith.agent

import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService

class ZenithQuickTileService : TileService() {
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, ZenithOverlayService::class.java).apply {
            action = ZenithOverlayService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }
}
