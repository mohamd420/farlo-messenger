package com.desertcomm.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.desertcomm.MainActivity
import com.desertcomm.security.HardwareKeystore

internal object MessageNotificationHelper {
    private const val MSG_CHANNEL_ID = "farlo_messages_v6"

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(MSG_CHANNEL_ID, "رسائل فارلو • Farlo Messages", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                setShowBadge(true)
            }
            nm.createNotificationChannel(ch)
        }
    }

    @Suppress("DEPRECATION")
    fun showIncoming(context: Context, senderId: String, title: String, body: String, unreadChatsCount: Int) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("open_chat_id", senderId)
        }
        val pi = PendingIntent.getActivity(context, senderId.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(context, MSG_CHANNEL_ID) else Notification.Builder(context)
        val locked = HardwareKeystore.isAppLockEnabled(context)
        val cleanBody = when {
            body.contains("HDIMG|") || body.contains("IMG:") -> "📷 صورة مشفّرة"
            body.contains("HDVOICE|") || body.contains("VOICE:") -> "🎤 رسالة صوتية"
            body.contains("VIDEO|") -> "🎬 فيديو"
            body.contains("FILE|") -> "📎 ملف مرفق"
            body.contains("CONTACT|") -> "👤 جهة اتصال"
            else -> body.take(160)
        }
        val notif = builder
            .setContentTitle(if (locked) "فارلو • Farlo" else title)
            .setContentText(if (locked) "رسالة جديدة مشفّرة" else cleanBody)
            .setDefaults(Notification.DEFAULT_ALL)
            .setVisibility(if (locked) Notification.VISIBILITY_PRIVATE else Notification.VISIBILITY_PUBLIC)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setAutoCancel(true)
            .setNumber(unreadChatsCount.coerceAtLeast(1))
            .setContentIntent(pi)
            .build()
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.notify(senderId.hashCode(), notif)
    }
}
