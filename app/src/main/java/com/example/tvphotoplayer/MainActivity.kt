package com.example.tvphotoplayer

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 数字标牌播放界面：
 *  - 本地素材目录内图片+视频按文件名顺序全屏循环
 *  - 图片显示 prefs.imageDurationSec 秒（淡入淡出），视频播完自动切下一个
 *  - 前台每 10 分钟从 Firebase Storage 同步一次素材，热更新播放列表
 *  - 遥控器：左/右 = 上一个/下一个，菜单键或连按 4 次返回键 = 进设置页
 */
class MainActivity : Activity() {

    companion object {
        private const val FADE_DURATION_MS = 500L
        private const val SYNC_INTERVAL_MS = 10 * 60 * 1000L
        private const val BACK_PRESS_COUNT_TO_SETUP = 4
        private const val BACK_PRESS_WINDOW_MS = 2000L

        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")
        private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "m4v", "3gp", "ts", "avi")

        fun mediaDir(activity: Activity, storeId: String): File =
            File(activity.getExternalFilesDir(null) ?: activity.filesDir, "media/$storeId")
    }

    private lateinit var imageFront: ImageView
    private lateinit var imageBack: ImageView
    private lateinit var playerView: PlayerView
    private lateinit var hintText: TextView

    private lateinit var prefs: Prefs
    private lateinit var syncer: MediaSyncer

    private var exoPlayer: ExoPlayer? = null
    private var playlist: List<File> = emptyList()
    private var currentIndex = -1
    private var currentFile: File? = null
    private var frontIsVisible = true

    private val mainHandler = Handler(Looper.getMainLooper())
    private val decodeExecutor = Executors.newSingleThreadExecutor()
    private var loadGeneration = 0

    private val scope = MainScope()
    private var syncJob: Job? = null

    private var backPressCount = 0
    private var lastBackPressTime = 0L

    private val advanceRunnable = Runnable { advance(1) }

    // ---------- 生命周期 ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        imageFront = findViewById(R.id.imageFront)
        imageBack = findViewById(R.id.imageBack)
        playerView = findViewById(R.id.playerView)
        hintText = findViewById(R.id.hintText)

        prefs = Prefs(this)
        syncer = MediaSyncer(this, prefs)

        if (prefs.storeId.isBlank()) {
            SetupActivity.launch(this)
        }
    }

    override fun onStart() {
        super.onStart()
        hideSystemUi()
        buildPlayer()
        reloadPlaylistFromDisk(resetPosition = true)
        startSyncLoop()
    }

    override fun onStop() {
        super.onStop()
        syncJob?.cancel()
        mainHandler.removeCallbacks(advanceRunnable)
        releasePlayer()
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        decodeExecutor.shutdownNow()
    }

    // ---------- 播放器 ----------

    private fun buildPlayer() {
        if (exoPlayer != null) return
        exoPlayer = ExoPlayer.Builder(this).build().also { player ->
            playerView.player = player
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) advance(1)
                }

                override fun onPlayerError(error: PlaybackException) {
                    // 坏视频不能卡住循环：稍等一下跳下一个
                    mainHandler.removeCallbacks(advanceRunnable)
                    mainHandler.postDelayed(advanceRunnable, 1000)
                }
            })
        }
    }

    private fun releasePlayer() {
        playerView.player = null
        exoPlayer?.release()
        exoPlayer = null
    }

    // ---------- 播放列表 ----------

    private fun isImage(file: File) = file.extension.lowercase() in IMAGE_EXTENSIONS
    private fun isVideo(file: File) = file.extension.lowercase() in VIDEO_EXTENSIONS

    private fun reloadPlaylistFromDisk(resetPosition: Boolean) {
        val files = mediaDir(this, prefs.storeId)
            .listFiles { f -> f.isFile && (isImage(f) || isVideo(f)) }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()

        val previous = currentFile
        playlist = files

        if (files.isEmpty()) {
            stopPlayback()
            showHint(buildString {
                append(getString(R.string.hint_no_media))
                append("\n\n门店ID: ")
                append(prefs.storeId.ifBlank { "未设置" })
                append("\n")
                append(prefs.lastSyncInfo)
            })
            return
        }
        hintText.visibility = View.GONE

        val keepIndex = if (!resetPosition && previous != null)
            files.indexOfFirst { it.absolutePath == previous.absolutePath }
        else -1

        if (keepIndex >= 0) {
            // 正在播的素材还在列表里：只校正下标，不打断播放
            currentIndex = keepIndex
        } else {
            currentIndex = -1
            mainHandler.removeCallbacks(advanceRunnable)
            advance(1)
        }
    }

    private fun stopPlayback() {
        mainHandler.removeCallbacks(advanceRunnable)
        exoPlayer?.stop()
        playerView.visibility = View.GONE
        currentFile = null
        currentIndex = -1
    }

    /** 前进 step 个素材（可为负），图片异步解码后淡入，视频交给 ExoPlayer */
    private fun advance(step: Int) {
        if (playlist.isEmpty()) return
        mainHandler.removeCallbacks(advanceRunnable)
        currentIndex = ((currentIndex + step) % playlist.size + playlist.size) % playlist.size
        val file = playlist[currentIndex]
        currentFile = file

        if (isVideo(file)) {
            loadGeneration++ // 作废还在解码中的图片任务
            playVideo(file)
        } else {
            showImage(file)
        }
    }

    private fun playVideo(file: File) {
        val player = exoPlayer ?: return
        playerView.visibility = View.VISIBLE
        player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
        player.prepare()
        player.playWhenReady = true
    }

    private fun showImage(file: File) {
        val generation = ++loadGeneration
        decodeExecutor.execute {
            val bitmap = decodeScaled(file)
            mainHandler.post {
                if (generation != loadGeneration || isFinishing) return@post
                if (bitmap == null) {
                    // 坏图：跳过，1 秒后下一个（避免整目录坏图时死循环刷屏）
                    mainHandler.postDelayed(advanceRunnable, 1000)
                    return@post
                }
                exoPlayer?.stop()
                crossfadeTo(bitmap)
                playerView.visibility = View.GONE
                mainHandler.postDelayed(advanceRunnable, prefs.imageDurationMs)
            }
        }
    }

    private fun crossfadeTo(bitmap: Bitmap) {
        val incoming = if (frontIsVisible) imageBack else imageFront
        val outgoing = if (frontIsVisible) imageFront else imageBack
        frontIsVisible = !frontIsVisible

        incoming.setImageBitmap(bitmap)
        incoming.alpha = 0f
        incoming.visibility = View.VISIBLE
        incoming.animate().alpha(1f).setDuration(FADE_DURATION_MS).start()
        outgoing.animate().alpha(0f).setDuration(FADE_DURATION_MS).start()
    }

    /** 按屏幕尺寸缩放解码，避免大图 OOM */
    private fun decodeScaled(file: File): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val metrics = resources.displayMetrics
            var sampleSize = 1
            while (bounds.outWidth / (sampleSize * 2) >= metrics.widthPixels ||
                bounds.outHeight / (sampleSize * 2) >= metrics.heightPixels
            ) {
                sampleSize *= 2
            }
            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sampleSize }
            )
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    // ---------- 素材同步 ----------

    private fun startSyncLoop() {
        syncJob?.cancel()
        syncJob = scope.launch {
            while (isActive) {
                doSync()
                delay(SYNC_INTERVAL_MS)
            }
        }
    }

    private suspend fun doSync() {
        val storeId = prefs.storeId
        if (storeId.isBlank()) return

        val result = withContext(Dispatchers.IO) {
            syncer.sync(storeId, mediaDir(this@MainActivity, storeId))
        }

        val time = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())
        prefs.lastSyncInfo = if (result.error == null)
            "上次同步: $time 成功"
        else
            "上次同步: $time 失败（${result.error}）"

        if (result.changed || playlist.isEmpty()) {
            reloadPlaylistFromDisk(resetPosition = false)
        }
    }

    // ---------- 遥控器按键 ----------

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                advance(1); return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                advance(-1); return true
            }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> {
                SetupActivity.launch(this); return true
            }
            KeyEvent.KEYCODE_BACK -> {
                // 标牌是 HOME 应用，返回键不退出；连按 4 次进设置页
                val now = SystemClock.elapsedRealtime()
                backPressCount = if (now - lastBackPressTime < BACK_PRESS_WINDOW_MS) backPressCount + 1 else 1
                lastBackPressTime = now
                if (backPressCount >= BACK_PRESS_COUNT_TO_SETUP) {
                    backPressCount = 0
                    SetupActivity.launch(this)
                }
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    // ---------- 其他 ----------

    private fun showHint(message: String) {
        hintText.text = message
        hintText.visibility = View.VISIBLE
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUi() {
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }
}
