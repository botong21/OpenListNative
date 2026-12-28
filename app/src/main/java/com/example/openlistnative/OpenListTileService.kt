package com.example.openlistnative

import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.example.openlistnative.OpenListService.ServerState

@RequiresApi(Build.VERSION_CODES.N)
class OpenListTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        renderTile(OpenListService.serverState)
    }

    override fun onClick() {
        super.onClick()
        when (OpenListService.serverState) {
            ServerState.STARTING, ServerState.STOPPING -> return
            ServerState.RUNNING -> {
                renderTile(ServerState.STOPPING)
                startService(Intent(this, OpenListService::class.java).apply {
                    action = OpenListService.ACTION_STOP
                })
            }
            ServerState.STOPPED -> {
                renderTile(ServerState.STARTING)
                val intent = Intent(this, OpenListService::class.java).apply {
                    action = OpenListService.ACTION_START
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent)
                } else {
                    startService(intent)
                }
            }
        }
    }

    private fun renderTile(currentState: ServerState) {
        qsTile?.apply {
            label = "OpenList"
            // 统一使用纯白单色 OpenList 图标，由系统自动进行蓝/灰染色
            icon = Icon.createWithResource(this@OpenListTileService, R.drawable.openlist_logo_white)


            when (currentState) {
                ServerState.STOPPED -> {
                    state = Tile.STATE_INACTIVE
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = "已停止"
                }
                ServerState.STARTING -> {
                    state = Tile.STATE_ACTIVE
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = "启动中..."
                }
                ServerState.RUNNING -> {
                    state = Tile.STATE_ACTIVE
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = "运行中"
                }
                ServerState.STOPPING -> {
                    state = Tile.STATE_INACTIVE
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = "停止中..."
                }
            }
            updateTile()
        }
    }
}
