package com.example.tvphotoplayer

import android.content.Context

/** 设备本地配置：storeId、图片时长、已下载素材的 md5 记录 */
class Prefs(context: Context) {

    companion object {
        const val DEFAULT_IMAGE_DURATION_SEC = 10
        const val MIN_IMAGE_DURATION_SEC = 3
        const val MAX_IMAGE_DURATION_SEC = 120
    }

    private val sp = context.getSharedPreferences("signage", Context.MODE_PRIVATE)

    var storeId: String
        get() = sp.getString("store_id", "") ?: ""
        set(value) = sp.edit().putString("store_id", value.trim()).apply()

    var imageDurationSec: Int
        get() = sp.getInt("image_duration_sec", DEFAULT_IMAGE_DURATION_SEC)
        set(value) = sp.edit()
            .putInt(
                "image_duration_sec",
                value.coerceIn(MIN_IMAGE_DURATION_SEC, MAX_IMAGE_DURATION_SEC)
            )
            .apply()

    val imageDurationMs: Long get() = imageDurationSec * 1000L

    /** 最近一次同步的结果描述，设置页展示用 */
    var lastSyncInfo: String
        get() = sp.getString("last_sync_info", "尚未同步") ?: ""
        set(value) = sp.edit().putString("last_sync_info", value).apply()

    // ---- 已下载文件的远端 md5 记录（避免每个周期重新哈希本地大文件）----

    fun getMd5(fileName: String): String = sp.getString("md5_$fileName", "") ?: ""

    fun putMd5(fileName: String, md5: String) =
        sp.edit().putString("md5_$fileName", md5).apply()

    fun removeMd5(fileName: String) = sp.edit().remove("md5_$fileName").apply()
}
