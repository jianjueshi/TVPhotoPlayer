package com.example.tvphotoplayer

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.GridLayout
import android.widget.TextView

/**
 * 设备设置页（遥控器 D-pad 操作，不依赖软键盘）：
 *  - 字符网格输入门店ID（数字+字母）
 *  - 图片显示时长加减
 *  - 显示 Firebase 配置状态 / 本地素材数量 / 上次同步结果
 *  - 退出应用入口（应用注册为 HOME 后需要一个出口）
 */
class SetupActivity : Activity() {

    companion object {
        private const val KEY_CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ-_"
        private const val MAX_STORE_ID_LENGTH = 24

        fun launch(context: Context) {
            context.startActivity(Intent(context, SetupActivity::class.java))
        }
    }

    private lateinit var prefs: Prefs
    private lateinit var storeIdText: TextView
    private lateinit var durationText: TextView
    private lateinit var statusText: TextView

    private var storeIdInput = ""
    private var durationSec = Prefs.DEFAULT_IMAGE_DURATION_SEC

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)

        prefs = Prefs(this)
        storeIdInput = prefs.storeId
        durationSec = prefs.imageDurationSec

        storeIdText = findViewById(R.id.storeIdText)
        durationText = findViewById(R.id.durationText)
        statusText = findViewById(R.id.statusText)

        buildKeyGrid()

        findViewById<Button>(R.id.btnBackspace).setOnClickListener {
            if (storeIdInput.isNotEmpty()) {
                storeIdInput = storeIdInput.dropLast(1)
                refresh()
            }
        }
        findViewById<Button>(R.id.btnClear).setOnClickListener {
            storeIdInput = ""
            refresh()
        }
        findViewById<Button>(R.id.btnDurationMinus).setOnClickListener {
            durationSec = (durationSec - 1).coerceAtLeast(Prefs.MIN_IMAGE_DURATION_SEC)
            refresh()
        }
        findViewById<Button>(R.id.btnDurationPlus).setOnClickListener {
            durationSec = (durationSec + 1).coerceAtMost(Prefs.MAX_IMAGE_DURATION_SEC)
            refresh()
        }
        findViewById<Button>(R.id.btnSave).setOnClickListener {
            prefs.storeId = storeIdInput
            prefs.imageDurationSec = durationSec
            finish() // 回到播放页，onStart 会重载列表并立即同步
        }
        findViewById<Button>(R.id.btnExit).setOnClickListener {
            finishAffinity()
        }

        refresh()
    }

    private fun buildKeyGrid() {
        val grid = findViewById<GridLayout>(R.id.keyGrid)
        KEY_CHARS.forEach { ch ->
            val button = Button(this).apply {
                text = ch.toString()
                isFocusable = true
                setOnClickListener {
                    if (storeIdInput.length < MAX_STORE_ID_LENGTH) {
                        storeIdInput += ch
                        refresh()
                    }
                }
            }
            grid.addView(button, GridLayout.LayoutParams().apply {
                width = resources.getDimensionPixelSize(R.dimen.key_button_size)
                height = GridLayout.LayoutParams.WRAP_CONTENT
            })
        }
        // 默认焦点给第一个字符键，保证 D-pad 一进来就能操作
        grid.post { grid.getChildAt(0)?.requestFocus() }
    }

    private fun refresh() {
        storeIdText.text = if (storeIdInput.isEmpty())
            getString(R.string.setup_store_id_empty)
        else
            storeIdInput
        durationText.text = getString(R.string.setup_duration_value, durationSec)

        val syncer = MediaSyncer(this, prefs)
        val mediaCount = if (prefs.storeId.isBlank()) 0
        else MainActivity.mediaDir(this, prefs.storeId).listFiles()?.count { it.isFile } ?: 0

        statusText.text = buildString {
            append("Firebase: ")
            append(if (syncer.isConfigured) "已配置" else "未配置（缺 google-services.json，仅播放本地缓存）")
            append("\n本地素材: ")
            append(mediaCount)
            append(" 个\n")
            append(prefs.lastSyncInfo)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUi()
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUi() {
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
    }
}
