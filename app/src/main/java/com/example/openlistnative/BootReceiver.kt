package com.example.openlistnative

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == "android.intent.action.QUICKBOOT_POWERON"
        ) {
            // 預留開關判斷：之後若在 App 內做設定開關，可讀取 SharedPreferences 控制
            val prefs = context.getSharedPreferences("openlist_prefs", Context.MODE_PRIVATE)
            val autoStart = prefs.getBoolean("auto_start", true) // 預設開啟

            if (autoStart) {
                Log.i(OpenListService.TAG, "收到开机广播，准备自动启动 OpenList 服务")
                val serviceIntent = Intent(context, OpenListService::class.java).apply {
                    this.action = OpenListService.ACTION_START
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(serviceIntent)
                } else {
                    context.startService(serviceIntent)
                }
            }
        }
    }
}