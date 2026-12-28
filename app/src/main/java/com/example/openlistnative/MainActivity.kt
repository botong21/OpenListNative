package com.example.openlistnative

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import openlistlib.Openlistlib
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONObject
import java.io.File


class MainActivity : AppCompatActivity() {

    private lateinit var btnSetPord: TextView
    private lateinit var webView: WebView

    private lateinit var btnToggle: Button
    private val serverUrl = "http://127.0.0.1:5244"

    private var waitingForStoragePermission = false // 记录是否正在等待用户授权文件权限

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 顶部状态栏设為纯白底+深色时间图标，保留顶部安全留白，避免遮挡“OpenList 管理”与关闭按钮
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        setContentView(R.layout.activity_main)

// 只给 mainRoot 设置 1 倍系统栏安全边距，避免双重叠加
        val mainRoot = findViewById<View>(R.id.mainRoot)
        ViewCompat.setOnApplyWindowInsetsListener(mainRoot) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            WindowInsetsCompat.CONSUMED
        }
        webView = findViewById(R.id.webView)
        btnSetPord = findViewById(R.id.btnSetPord)
        btnToggle = findViewById(R.id.btnToggle)
        val btnRefresh: Button = findViewById(R.id.btnRefresh)
        val btnSetPwd: Button = findViewById(R.id.btnSetPwd)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            databaseEnabled = true
        }
        webView.webViewClient = WebViewClient()
        webView.webChromeClient = WebChromeClient()


        val layoutControls = findViewById<android.view.View>(R.id.layoutControls)
        val btnCollapse = findViewById<android.widget.ImageButton>(R.id.btnCollapse)
        var isExpanded = true

        btnCollapse.setOnClickListener {
            isExpanded = !isExpanded
            if (isExpanded) {
                layoutControls.visibility = android.view.View.VISIBLE
                btnCollapse.rotation = 0f   // 箭头朝左，提示可收起
            } else {
                layoutControls.visibility = android.view.View.GONE
                btnCollapse.rotation = 180f // 箭头旋转朝右，提示可展开
            }
        }
        val btnEditConfig: Button = findViewById(R.id.btnEditConfig)
        btnEditConfig.setOnClickListener {
            showEditConfigDialog()
        }
        if (hasAllFilesPermission()) {
            startServer()
        } else {
            waitingForStoragePermission = true
            requestAllFilesPermission()
        }
        // 启停按钮
        btnToggle.setOnClickListener {
            if (!OpenListService.isRunning) {
                startServer()
            } else {
                val stopIntent = Intent(this, OpenListService::class.java).apply {
                    action = OpenListService.ACTION_STOP
                }
                startService(stopIntent)
                btnSetPord.text = "已停止"
                btnToggle.text = "启动"
            }
        }

        // 刷新按钮
        btnRefresh.setOnClickListener {
            webView.loadUrl(serverUrl)
        }

        // 一键设置 admin 登录密码（直接调用 Go 导出方法，省去翻日志查随机密码）
        btnSetPwd.setOnClickListener {
            showSetPasswordDialog()
        }

        // 手机返回键：网页后退或退到后台保活
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    moveTaskToBack(true)
                }
            }
        })
        btnSetPord.setOnClickListener {
            val dataDir = getExternalFilesDir("data") ?: java.io.File(filesDir, "data")
            val configFile = java.io.File(dataDir, "config.json")
            var currentPort = 5244
            if (configFile.exists()) {
                try {
                    val json = org.json.JSONObject(configFile.readText())
                    currentPort = json.optJSONObject("scheme")?.optInt("http_port", 5244) ?: 5244
                } catch (_: Exception) {
                }
            }

            val input = android.widget.EditText(this).apply {
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setText(currentPort.toString())
                setSelection(text.length)
                hint = "输入端口号 (1024-65535)"
            }

            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("修改服务端口")
                .setView(input)
                .setPositiveButton("保存并重启") { _, _ ->
                    val newPort = input.text.toString().toIntOrNull()
                    if (newPort == null || newPort !in 1024..65535) {
                        android.widget.Toast.makeText(
                            this,
                            "请输入有效的端口号 (1024~65535)",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                        return@setPositiveButton
                    }

                    try {
                        if (!dataDir.exists()) dataDir.mkdirs()
                        val json = if (configFile.exists()) {
                            org.json.JSONObject(configFile.readText())
                        } else {
                            org.json.JSONObject()
                        }
                        val scheme = json.optJSONObject("scheme") ?: org.json.JSONObject().also {
                            json.put("scheme", it)
                        }
                        scheme.put("http_port", newPort)
                        configFile.writeText(json.toString(2))

                        // 更新显示并重启服务
                        btnSetPord.text = "$newPort ✎"
                        restartServiceWithNewPort(newPort)
                    } catch (e: Exception) {
                        android.widget.Toast.makeText(
                            this,
                            "保存失败: ${e.message}",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
        // 打开即自动启动
        startServer()
    }

    private fun startServer() {
        val intent = Intent(this, OpenListService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }

        btnToggle.text = "停止"
        var port = 5244
        // 读取 config.json 中的实际端口并显示出来
        val dataDir = getExternalFilesDir("data") ?: java.io.File(filesDir, "data")
        val configFile = java.io.File(dataDir, "config.json")
        if (configFile.exists()) {
            try {
                val json = org.json.JSONObject(configFile.readText())
                port = json.optJSONObject("scheme")?.optInt("http_port", 5244) ?: 5244
            } catch (_: Exception) {
            }
        }
        btnSetPord.text = "$port"
        Handler(Looper.getMainLooper()).postDelayed({
            webView.loadUrl(serverUrl)
        }, 1800)
    }

    private fun showSetPasswordDialog() {
        val input = EditText(this).apply { hint = "输入新的 admin 密码" }
        AlertDialog.Builder(this)
            .setTitle("重置管理员密码")
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                val pwd = input.text.toString().trim()
                if (pwd.isNotEmpty()) {
                    OpenListService.coreExecutor.execute {
                        try {
                            Openlistlib.setAdminPassword(pwd)
                            runOnUiThread {
                                Toast.makeText(this, "admin 密码已更新", Toast.LENGTH_SHORT).show()
                            }
                        } catch (e: Exception) {
                            runOnUiThread {
                                Toast.makeText(this, "设置失败: ${e.message}", Toast.LENGTH_SHORT)
                                    .show()
                            }
                        }
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun restartServiceWithNewPort(port: Int) {
        android.widget.Toast.makeText(
            this,
            "端口已改为 $port，正在重启服务...",
            android.widget.Toast.LENGTH_SHORT
        ).show()

        // 1. 先发送指令停止正在运行的旧端口服务
        startService(Intent(this, OpenListService::class.java).apply {
            action = OpenListService.ACTION_STOP
        })

        // 2. 延迟 1.5 秒等旧端口彻底释放后，重新启动服务
        webView.postDelayed({
            val startIntent = Intent(this, OpenListService::class.java).apply {
                action = OpenListService.ACTION_START
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                startForegroundService(startIntent)
            } else {
                startService(startIntent)
            }

            // 3. 再延迟 1.5 秒等 Go 核心就绪后，让网页加载新的端口地址
            webView.postDelayed({
                webView.loadUrl("http://127.0.0.1:$port")
            }, 1500)
        }, 1500)

    }

    override fun onResume() {
        super.onResume()
        if (waitingForStoragePermission && hasAllFilesPermission()) {
            waitingForStoragePermission = false
            Toast.makeText(this, "文件访问权限已生效，正在启动服务...", Toast.LENGTH_SHORT).show()
            // 若服务之前已在运行，先停止再启动以确保 Go 核心获取最新存储挂载权限
            if (OpenListService.isRunning) {
                startService(Intent(this, OpenListService::class.java).apply {
                    action = OpenListService.ACTION_STOP
                })
                Handler(Looper.getMainLooper()).postDelayed({ startServer() }, 1200)
            } else {
                startServer()
            }
        }
    }

    private fun hasAllFilesPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    private fun requestAllFilesPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Toast.makeText(this, "请开启「所有文件访问权限」以访问本地存储", Toast.LENGTH_LONG).show()
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }
    }
    private fun showEditConfigDialog() {
        val dataDir = getExternalFilesDir("data") ?: File(filesDir, "data")
        val configFile = File(dataDir, "config.json")
        if (!configFile.exists()) {
            Toast.makeText(this, "配置文件尚未生成，请先启动一次服务", Toast.LENGTH_SHORT).show()
            return
        }

        val backupDir = File(dataDir, "backups").apply { if (!exists()) mkdirs() }
        val rawContent = try {
            // 格式化缩进显示，方便手机端阅读和修改
            JSONObject(configFile.readText()).toString(2)
        } catch (e: Exception) {
            configFile.readText()
        }

        val editText = EditText(this).apply {
            setText(rawContent)
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setHorizontallyScrolling(false)
            maxLines = 18
            setPadding(32, 24, 32, 24)
        }

        AlertDialog.Builder(this)
            .setTitle("编辑 config.json（保存前自动备份）")
            .setView(editText)
            .setPositiveButton("校验并保存重启") { _, _ ->
                val newText = editText.text.toString().trim()
                try {
                    // 1. 严格校验 JSON 语法并美化格式，防止改错符号导致无法启动
                    val formattedJson = JSONObject(newText).toString(2)
                    val newPort = JSONObject(newText).optJSONObject("scheme")?.optInt("http_port", 5244) ?: 5244

                    // 2. 自动创建带时间戳的备份文件（保留最近 5 份）
                    val timeStamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(java.util.Date())
                    File(backupDir, "config_$timeStamp.json.bak").writeText(configFile.readText())
                    backupDir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }

                    Toast.makeText(this, "已自动备份，正在停止服务并写入新配置...", Toast.LENGTH_SHORT).show()

                    // 3. 先停止运行中的服务，防止 Go 核心退出时回写旧配置覆盖
                    startService(Intent(this, OpenListService::class.java).apply {
                        action = OpenListService.ACTION_STOP
                    })

                    // 4. 延迟 1.5 秒待服务彻底停止后，安全写入配置并重启
                    webView.postDelayed({
                        try {
                            configFile.writeText(formattedJson)
                            btnSetPord.text = "$newPort"
                            val startIntent = Intent(this, OpenListService::class.java).apply {
                                action = OpenListService.ACTION_START
                            }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                startForegroundService(startIntent)
                            } else {
                                startService(startIntent)
                            }

                            webView.postDelayed({
                                webView.loadUrl("http://127.0.0.1:$newPort")
                                Toast.makeText(this, "配置已生效并重启完成", Toast.LENGTH_SHORT).show()
                            }, 1500)
                        } catch (e: Exception) {
                            Toast.makeText(this, "写入失败: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }, 1500)
                } catch (e: Exception) {
                    Toast.makeText(this, "JSON 格式有误，已拦截保存: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
            .setNeutralButton("恢复上次备份") { _, _ ->
                val latestBackup = backupDir.listFiles()?.maxByOrNull { it.lastModified() }
                if (latestBackup == null) {
                    Toast.makeText(this, "暂无历史备份文件", Toast.LENGTH_SHORT).show()
                } else {
                    configFile.writeText(latestBackup.readText())
                    Toast.makeText(this, "已恢复至备份: ${latestBackup.name}，正在重启...", Toast.LENGTH_SHORT).show()
                    restartServiceWithNewPort(
                        JSONObject(configFile.readText()).optJSONObject("scheme")?.optInt("http_port", 5244) ?: 5244
                    )
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }


}