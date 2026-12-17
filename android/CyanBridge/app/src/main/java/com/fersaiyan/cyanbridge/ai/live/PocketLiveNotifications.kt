package com.fersaiyan.cyanbridge.ai.live

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.fersaiyan.cyanbridge.R

/**
 * 🛡️ API 과금 가드레일의 알림 (v5, 2026-12-17) — the one ongoing notification the Live screen posts when
 * the user leaves the app while a session is still running (or while a 📺 화면 공유 코치 is coaching
 * from the background):
 *
 * - what is running and how long it has run,
 * - the estimate so far ([LiveCostGuard.detailLine]),
 * - how long until the 📴 백그라운드 자동 종료 closes it,
 * - a ⏹ 중지 action, so a session the user forgot is one tap away from ending.
 *
 * The action is a broadcast the Live screen receives (a dynamic, non-exported receiver), so the stop
 * button works exactly like the screen's own 중지 button and nothing is exposed to other apps.
 */
object PocketLiveNotifications {
    const val ACTION_STOP = "com.joynet.geminipocket.action.POCKET_LIVE_STOP"

    private const val CHANNEL_ID = "pocket_live_guard"
    private const val NOTIFICATION_ID = 7066

    /** Posts (or updates) the ongoing session notification. */
    fun show(context: Context, title: String, text: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Live 진행 중", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Live 세션이 켜져 있는 동안 표시됩니다"
                        setShowBadge(false)
                    },
                )
            }
            val stopIntent = PendingIntent.getBroadcast(
                context,
                1,
                Intent(ACTION_STOP).setPackage(context.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(NotificationCompat.Action.Builder(0, "⏹ 중지", stopIntent).build())
                .build()
            manager.notify(NOTIFICATION_ID, notification)
        }
    }

    /** Removes it when the screen comes back or the session ends. */
    fun cancel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { manager.cancel(NOTIFICATION_ID) }
    }
}
