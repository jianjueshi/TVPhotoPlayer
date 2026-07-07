package com.example.tvphotoplayer

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.ktx.Firebase
import com.google.firebase.storage.ktx.storage
import kotlinx.coroutines.tasks.await
import java.io.File

/**
 * Firebase Storage 差量同步：
 *  - 远端目录 stores/{storeId}/ 与本地素材目录逐文件对比 md5（Storage 元数据自带）
 *  - 新增/变更 → 下载到 .tmp 再改名，避免半截文件进播放列表
 *  - 远端已删除 → 本地同步删除
 *  - 任何异常都吞掉并返回错误描述，由下个周期重试，不影响本地播放
 */
class MediaSyncer(context: Context, private val prefs: Prefs) {

    data class Result(val changed: Boolean, val error: String? = null)

    private val appContext = context.applicationContext

    /** app/google-services.json 不存在时 Firebase 不会初始化，同步整体跳过 */
    val isConfigured: Boolean
        get() = FirebaseApp.getApps(appContext).isNotEmpty()

    suspend fun sync(storeId: String, mediaDir: File): Result {
        if (storeId.isBlank()) return Result(false, "未设置门店ID")
        if (!isConfigured) return Result(false, "Firebase 未配置")
        mediaDir.mkdirs()

        return try {
            val ref = Firebase.storage.reference.child("stores/$storeId")
            val listing = ref.listAll().await()
            var changed = false
            val remoteNames = mutableSetOf<String>()

            for (item in listing.items) {
                remoteNames += item.name
                val local = File(mediaDir, item.name)
                val remoteMd5 = item.metadata.await().md5Hash ?: ""
                if (local.exists() && prefs.getMd5(item.name) == remoteMd5) continue

                val tmp = File(mediaDir, item.name + ".tmp")
                item.getFile(tmp).await()
                if (local.exists()) local.delete()
                if (tmp.renameTo(local)) {
                    prefs.putMd5(item.name, remoteMd5)
                    changed = true
                } else {
                    tmp.delete()
                }
            }

            // 清理：远端已删除的素材 + 上次崩溃残留的 .tmp
            mediaDir.listFiles()?.forEach { f ->
                if (f.name.endsWith(".tmp")) {
                    f.delete()
                } else if (f.name !in remoteNames) {
                    f.delete()
                    prefs.removeMd5(f.name)
                    changed = true
                }
            }

            Result(changed)
        } catch (e: Exception) {
            Result(false, e.message ?: e.javaClass.simpleName)
        }
    }
}
