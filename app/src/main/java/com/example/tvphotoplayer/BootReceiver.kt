package com.example.tvphotoplayer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 开机自启兜底：HOME 注册在部分品牌固件上不生效（不弹桌面选择器）时，
 * 靠 BOOT_COMPLETED 广播拉起播放界面。
 * 注意 Android 10+ 限制后台启动 Activity，此路径主要对老设备有效；
 * 新设备依赖把本应用设为默认桌面。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val launch = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(launch)
        } catch (_: Exception) {
        }
    }
}
