package com.example.openlistnative

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.app.NotificationCompat
import openlistlib.Event
import openlistlib.LogCallback
import openlistlib.Openlistlib
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

class OpenListService : Service(), Event, LogCallback {

    enum class ServerState {
        STOPPED,   // 已停止
        STARTING,  // 启动中
        RUNNING,   // 运行中
        STOPPING   // 停止中
    }

    companion object {
        const val TAG = "OpenListNative"
        const val CHANNEL_ID = "openlist_native_channel"
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "STOP_SERVER"
        const val ACTION_STATE_CHANGED = "com.example.openlistnative.STATE_CHANGED"

        val coreExecutor = Executors.newSingleThreadExecutor { Thread(it, "openlist-core") }

        @Volatile
        var serverState: ServerState = ServerState.STOPPED
            private set

        val isRunning: Boolean
            get() = serverState == ServerState.RUNNING
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopOpenList()
            return START_NOT_STICKY
        }

        // 挂起前台通知栏保活（初始显示启动中）
        startForeground(1001, buildNotification("OpenList 启动中", "正在初始化核心服务..."))

        // 启动 Go 核心
        startOpenList()
        return START_STICKY
    }

    private fun updateState(newState: ServerState) {
        serverState = newState
        // 1. 发送广播通知 MainActivity 更新页面
        sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName))
        // 2. 主动通知控制中心刷新卡片状态
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            TileService.requestListeningState(
                this,
                ComponentName(this, OpenListTileService::class.java)
            )
        }
        // 3. 同步更新状态栏通知文字
        if (newState == ServerState.RUNNING) {
            getSystemService(NotificationManager::class.java)
                .notify(1001, buildNotification("OpenList 服务运行中", "本机及局域网端口: 5244"))
        }
    }

    private fun startOpenList() {
        if (serverState == ServerState.STARTING || serverState == ServerState.RUNNING) return
        updateState(ServerState.STARTING)

        coreExecutor.execute {
            try {
                if (Openlistlib.isRunning("")) {
                    updateState(ServerState.RUNNING)
                    Log.i(TAG, "OpenList 已在运行中")
                    return@execute
                }

                val dataDir = (getExternalFilesDir("data") ?: File(filesDir, "data")).apply {
                    if (!exists()) mkdirs()
                }.absolutePath

                val configFile = File(dataDir, "config.json")
                if (configFile.exists()) {
                    try {
                        val json = JSONObject(configFile.readText())
                        val scheme = json.optJSONObject("scheme")
                        if (scheme != null && scheme.optString("address") != "0.0.0.0") {
                            scheme.put("address", "0.0.0.0")
                            configFile.writeText(json.toString(2))
                            Log.i(TAG, "已自动将监听地址修正为 0.0.0.0")
                        }
                    } catch (e: Exception) {
                        Log.i(TAG, "修正配置失败: ${e.message}")
                    }
                }

                Log.i(TAG, "正在初始化 OpenList，数据目录: $dataDir")
                Openlistlib.setConfigData(dataDir)
                Openlistlib.setConfigLogStd(true)
                Openlistlib.init(this, this)

                val options = JSONObject().put("mode", "lan").toString()
                Openlistlib.startWithOptions(options)

                Thread.sleep(1000)
                val running = Openlistlib.isRunning("")
                updateState(if (running) ServerState.RUNNING else ServerState.STOPPED)
                Log.i(TAG, "OpenList 启动结果: state=$serverState")
            } catch (e: Throwable) {
                Log.e(TAG, "OpenList 启动异常", e)
                updateState(ServerState.STOPPED)
            }
        }
    }

    private fun stopOpenList() {
        if (serverState == ServerState.STOPPING || serverState == ServerState.STOPPED) return
        updateState(ServerState.STOPPING)

        coreExecutor.execute {
            try {
                if (Openlistlib.isRunning("")) {
                    Openlistlib.forceDBSync()
                    Openlistlib.shutdown(5000)
                }
            } catch (e: Throwable) {
                Log.e(TAG, "停止服务异常", e)
            } finally {
                updateState(ServerState.STOPPED)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
                stopSelf()
            }
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.openlist_logo)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        updateState(ServerState.STOPPED)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ---- Go 核心回调实现 ----

    override fun onLog(level: Short, time: Long, log: String) {
        Log.i("OpenListGo", log)
    }

    override fun onShutdown(type: String) {
        Log.w(TAG, "Go 核心已停止: $type")
        updateState(ServerState.STOPPED)
    }

    override fun onStartError(type: String, msg: String) {
        Log.e(TAG, "Go 核心启动错误 [$type]: $msg")
        updateState(ServerState.STOPPED)
    }

    override fun onProcessExit(code: Long) {
        Log.w(TAG, "Go 进程退出: $code")
        updateState(ServerState.STOPPED)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "OpenList 后台服务", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}
