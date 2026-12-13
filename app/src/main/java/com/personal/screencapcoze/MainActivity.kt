package com.personal.screencapcoze

import android.Manifest
import android.app.Activity
import android.app.StatusBarManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 主界面 Activity
 *
 * 功能：
 * 1. 首次授权 MediaProjection（截图权限）
 * 2. 打开配置页面
 * 3. 接收来自 Tile 的点击意图
 * 4. 显示截图/上传结果
 */
class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "MainActivity"
        const val REQUEST_MEDIA_PROJECTION = 1001
        const val REQUEST_READ_MEDIA_IMAGES = 1002

        /** 带此 extra 打开时，不执行「已配置→自动跳转小弹窗」的路由（如从通知、弹窗设置页进入） */
        const val EXTRA_NO_AUTO_ROUTE = "no_auto_route"
    }

    private var isFromTile = false
    private lateinit var tvStatus: TextView
    private lateinit var tvResult: TextView
    private lateinit var btnTestCapture: MaterialButton
    private lateinit var noteCard: NoteCardController
    private lateinit var mediaProjectionManager: MediaProjectionManager

    // 监听系统截图
    private val observerScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var screenshotObserver: ScreenshotObserver

    /** 接收截图完成广播 */
    private val captureDoneReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ScreenCaptureService.ACTION_UPLOAD_STARTED) {
                noteCard.onUploadStarted(
                    intent.getStringExtra(ScreenCaptureService.EXTRA_PREVIEW_URI)
                )
                return
            }
            val success = intent?.getBooleanExtra(ScreenCaptureService.EXTRA_SUCCESS, false) ?: false
            val errorMsg = intent?.getStringExtra(ScreenCaptureService.EXTRA_ERROR_MSG) ?: ""
            noteCard.onUploadDone(success, errorMsg)

            if (success) {
                tvStatus.text = getString(R.string.status_done)
                tvResult.text = "截图已成功上传到 foubow!"
            } else {
                tvStatus.text = getString(R.string.status_error)
                tvResult.text = "错误: $errorMsg"
            }

            // 如果是从 Tile 触发的，完成后关闭 Activity
            if (isFromTile) {
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        tvStatus = findViewById(R.id.tvStatus)
        tvResult = findViewById(R.id.tvResult)
        btnTestCapture = findViewById(R.id.btnTestCapture)
        noteCard = NoteCardController(this)

        val btnAuthorize = findViewById<MaterialButton>(R.id.btnAuthorize)
        val btnSettings = findViewById<MaterialButton>(R.id.btnSettings)
        val btnAddTile = findViewById<MaterialButton>(R.id.btnAddTile)

        // 授权按钮 -> 弹出 MediaProjection 授权对话框
        btnAuthorize.setOnClickListener {
            noteCard.resetForNewCapture()
            requestMediaProjection()
        }

        // 设置按钮 -> 打开配置页
        btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        // 添加 Tile 到控制中心 -> 调用系统 API 弹出添加对话框
        btnAddTile.setOnClickListener {
            requestAddTile()
        }

        // 测试截图按钮 -> 手动触发截图（需先授权）
        btnTestCapture.setOnClickListener {
            noteCard.resetForNewCapture()
            requestMediaProjection()
        }

        // 截图相册 -> 查看所有通过 App 截图保存的图片
        findViewById<MaterialButton>(R.id.btnGallery).setOnClickListener {
            startActivity(Intent(this, GalleryActivity::class.java))
        }

        // 检查更新入口（手动）
        val btnCheckUpdate = findViewById<TextView>(R.id.btnCheckUpdate)
        btnCheckUpdate.text = "检查更新 · 当前 v${Updater.currentVersionName(this)}"
        btnCheckUpdate.setOnClickListener { checkForUpdate(manual = true) }

        // 管理后台入口（使用指南第 6 步）：点击在浏览器打开，不展示原链接
        findViewById<MaterialButton>(R.id.btnOpenPortal).setOnClickListener {
            val url = getString(R.string.portal_url)
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e: Exception) {
                Toast.makeText(this, "无法打开浏览器", Toast.LENGTH_SHORT).show()
            }
        }

        // 注册截图完成广播
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(captureDoneReceiver,
                IntentFilter().apply {
                    addAction(ScreenCaptureService.ACTION_CAPTURE_DONE)
                    addAction(ScreenCaptureService.ACTION_UPLOAD_STARTED)
                },
                Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(captureDoneReceiver,
                IntentFilter().apply {
                    addAction(ScreenCaptureService.ACTION_CAPTURE_DONE)
                    addAction(ScreenCaptureService.ACTION_UPLOAD_STARTED)
                })
        }

        // 注册系统截图监听
        screenshotObserver = ScreenshotObserver(this, observerScope)
        requestScreenshotObserverPermission()

        // 检查是否从 Tile 触发
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        // 更新 Activity 的 intent，使 getIntent() 拿到最新 intent
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        when {
            intent?.action == ScreenCapTileService.ACTION_FROM_TILE -> {
                isFromTile = true
                Log.d(TAG, "Launched from Quick Settings Tile")
                tvStatus.text = "来自控制中心，准备请求截图权限"
                Toast.makeText(this, "请确认截图权限", Toast.LENGTH_SHORT).show()
                // 从 Tile 触发时，立即请求授权然后截图
                requestMediaProjection()
            }
            else -> {
                isFromTile = false
                // 显示测试按钮（仅在配置完成后）
                val prefs = getSharedPreferences("coze_config", Context.MODE_PRIVATE)
                val hasConfig = prefs.getString("coze_access_token", "")?.isNotEmpty() == true
                btnTestCapture.visibility = if (hasConfig) android.view.View.VISIBLE else android.view.View.GONE

                val noAutoRoute = intent?.getBooleanExtra(EXTRA_NO_AUTO_ROUTE, false) == true
                if (hasConfig && !noAutoRoute) {
                    // 外部快捷启动（荣耀 AI 键 / 快捷服务 / 桌面图标）：
                    // 先静默检查更新（有更新则留在本页弹更新框），否则跳转小弹窗并自动开始截图
                    observerScope.launch {
                        val info = Updater.checkForUpdate(this@MainActivity)
                        if (info != null) {
                            showUpdateDialog(info)
                        } else {
                            val popup = Intent(this@MainActivity, PopupActivity::class.java).apply {
                                putExtra(PopupActivity.EXTRA_AUTO_CAPTURE, true)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            }
                            startActivity(popup)
                            finish()
                        }
                    }
                } else {
                    // 从弹窗设置页 / 通知进入，或尚未配置 API Key：正常显示主界面并检查更新
                    checkForUpdate(manual = false)
                }
            }
        }
    }

    /**
     * 请求 MediaProjection 授权
     *
     * 系统会弹出一个确认对话框，用户确认后回调 onActivityResult
     */
    private fun requestMediaProjection() {
        // 检查是否已配置 foubow API Key
        val prefs = getSharedPreferences("coze_config", Context.MODE_PRIVATE)
        val token = prefs.getString("coze_access_token", "")

        if (token.isNullOrEmpty()) {
            tvStatus.text = "请先配置 foubow API Key（fob_ 开头）"
            tvResult.text = "点击「打开设置」按钮进行配置"
            startActivity(Intent(this, SettingsActivity::class.java))
            return
        }

        tvStatus.text = getString(R.string.status_capturing)
        Toast.makeText(this, "请允许截图权限", Toast.LENGTH_SHORT).show()
        val intent = mediaProjectionManager.createScreenCaptureIntent()
        startActivityForResult(intent, REQUEST_MEDIA_PROJECTION)
    }

    /**
     * 请求读取媒体图片权限，用于监听系统截图
     */
    private fun requestScreenshotObserverPermission() {
        val permission = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> Manifest.permission.READ_MEDIA_IMAGES
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.M -> Manifest.permission.READ_EXTERNAL_STORAGE
            else -> null
        }

        if (permission == null) {
            registerScreenshotObserver()
            return
        }

        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            registerScreenshotObserver()
        } else {
            ActivityCompat.requestPermissions(this, arrayOf(permission), REQUEST_READ_MEDIA_IMAGES)
        }
    }

    private fun registerScreenshotObserver() {
        contentResolver.registerContentObserver(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            true,
            screenshotObserver
        )
        Log.d(TAG, "Screenshot observer registered")
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_READ_MEDIA_IMAGES) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                registerScreenshotObserver()
            } else {
                Toast.makeText(this, "未授予读取图片权限，无法监听系统截图", Toast.LENGTH_LONG).show()
            }
        }
    }

    /**
     * 请求添加 Tile 到 Quick Settings 控制中心
     *
     * 调用 StatusBarManager.requestAddTileService()（API 33+）
     * 系统会弹出对话框让用户确认添加
     */
    private fun requestAddTile() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this, "需要 Android 13 以上版本", Toast.LENGTH_SHORT).show()
            return
        }

        val statusBarManager = getSystemService(StatusBarManager::class.java)
        val componentName = ComponentName(this, ScreenCapTileService::class.java)
        val tileLabel = getString(R.string.tile_label)
        val icon = Icon.createWithResource(this, R.drawable.ic_braces)

        statusBarManager.requestAddTileService(
            componentName,
            tileLabel,
            icon,
            mainExecutor
        ) { result ->
            when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> {
                    Toast.makeText(this, "已添加到控制中心", Toast.LENGTH_SHORT).show()
                    Log.d(TAG, "Tile added to Quick Settings")
                }
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> {
                    Toast.makeText(this, "已经在控制中心了", Toast.LENGTH_SHORT).show()
                    Log.d(TAG, "Tile already added")
                }
                else -> {
                    Toast.makeText(this, "添加结果: $result", Toast.LENGTH_SHORT).show()
                    Log.w(TAG, "Tile add result: $result")
                }
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == REQUEST_MEDIA_PROJECTION) {
            if (resultCode == Activity.RESULT_OK && data != null) {
                Log.d(TAG, "MediaProjection authorized")
                tvStatus.text = getString(R.string.status_capturing)

                // 启动截图服务（备注改为上传完成后在备注页填写）
                ScreenCaptureService.startCapture(this, resultCode, data)
            } else {
                Log.d(TAG, "MediaProjection denied")
                tvStatus.text = getString(R.string.status_error)
                tvResult.text = "截图权限被拒绝"

                if (isFromTile) {
                    finish()
                }
            }
        }
    }

    // ---- 应用内更新 ----

    /**
     * 检查更新。
     * @param manual 是否为用户手动点击触发（true 时无新版本会给出提示）
     */
    private fun checkForUpdate(manual: Boolean) {
        observerScope.launch {
            val info = Updater.checkForUpdate(this@MainActivity)
            if (info == null) {
                if (manual) {
                    Toast.makeText(
                        this@MainActivity,
                        "已是最新版本 v${Updater.currentVersionName(this@MainActivity)}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                return@launch
            }
            showUpdateDialog(info)
        }
    }

    private fun showUpdateDialog(info: Updater.UpdateInfo) {
        val msg = buildString {
            append("发现新版本 v${info.versionName}\n")
            append("当前版本 v${Updater.currentVersionName(this@MainActivity)}\n\n")
            if (info.notes.isNotBlank()) {
                append(stripMarkdown(info.notes).take(600))
            }
        }
        AlertDialog.Builder(this)
            .setTitle("发现新版本")
            .setMessage(msg)
            .setPositiveButton("立即更新") { _, _ -> startUpdateDownload(info) }
            .setNegativeButton("稍后", null)
            .show()
    }

    /** 去掉 Release 说明里的 Markdown 符号，弹窗只显示纯文本 */
    private fun stripMarkdown(text: String): String {
        return text
            .replace(Regex("^#{1,6}\\s*", RegexOption.MULTILINE), "")
            .replace("**", "")
            .replace("__", "")
            .replace(Regex("`+"), "")
            .replace(Regex("^>\\s?", RegexOption.MULTILINE), "")
            .replace(Regex("^[-*]\\s+", RegexOption.MULTILINE), "· ")
            .replace(Regex("\\[(.+?)\\]\\(.+?\\)"), "$1")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    private fun startUpdateDownload(info: Updater.UpdateInfo) {
        val density = resources.displayMetrics.density
        val pad = (24 * density).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val tv = TextView(this).apply { text = "正在下载 0%" }
        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        container.addView(tv)
        container.addView(pb)

        val dialog = AlertDialog.Builder(this)
            .setTitle("正在下载更新")
            .setView(container)
            .setCancelable(false)
            .show()

        observerScope.launch {
            val file = Updater.downloadApk(this@MainActivity, info) { p ->
                runOnUiThread {
                    pb.progress = p
                    tv.text = "正在下载 $p%"
                }
            }
            dialog.dismiss()

            if (file == null) {
                Toast.makeText(this@MainActivity, "下载失败，请稍后重试", Toast.LENGTH_SHORT).show()
                return@launch
            }

            Toast.makeText(this@MainActivity, "下载完成，即将安装", Toast.LENGTH_SHORT).show()
            val ok = Updater.installApk(this@MainActivity, file)
            if (!ok) {
                Toast.makeText(this@MainActivity, "无法启动安装", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(captureDoneReceiver)
        } catch (e: Exception) {
            // 忽略
        }
        try {
            contentResolver.unregisterContentObserver(screenshotObserver)
        } catch (e: Exception) {
            // 忽略
        }
        observerScope.cancel()
    }
}
