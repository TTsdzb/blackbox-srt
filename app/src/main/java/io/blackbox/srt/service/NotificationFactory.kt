package io.blackbox.srt.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import io.blackbox.srt.R
import io.blackbox.srt.config.StreamSettings
import io.blackbox.srt.stream.StreamPhase
import io.blackbox.srt.stream.StreamState
import io.blackbox.srt.ui.MainActivity

/**
 * Builds low-profile ongoing foreground notifications with customizable disguised wording.
 */
object NotificationFactory {
    const val CHANNEL_ID = "sync_guard_channel"
    const val NOTIFICATION_ID = 1042

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "设备同步服务",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "用于同步设备配置与后台连接状态"
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
    }

    fun build(
        context: Context,
        settings: StreamSettings,
        streamState: StreamState
    ): Notification {
        ensureChannel(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val (title, body) = resolveTitleAndBody(settings, streamState)

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(resolveSmallIconRes(settings))
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(pendingIntent)
            .build()
    }

    fun resolveSmallIconRes(settings: StreamSettings): Int {
        return if (settings.disguiseNotificationIdentity) {
            R.drawable.ic_notif_gms_disguised
        } else {
            R.drawable.ic_sync_disguised
        }
    }

    fun resolveTitleAndBody(
        settings: StreamSettings,
        streamState: StreamState
    ): Pair<String, String> {
        val title = settings.notificationTitle.ifBlank { "设备同步服务" }
        val body = if (settings.showLiveStatusInNotification) {
            val kbps = streamState.currentBitrateBps / 1000
            val phaseLabel = when (streamState.phase) {
                StreamPhase.STREAMING -> "运行中 (${kbps}kbps)"
                StreamPhase.CONNECTING -> "正在连接…"
                StreamPhase.RECONNECTING -> "重连中 #${streamState.reconnectAttempt}"
                StreamPhase.ERROR -> "异常: ${streamState.lastError ?: "未知"}"
                StreamPhase.IDLE -> "待机"
            }
            "${settings.notificationText.ifBlank { "设备同步" }} · $phaseLabel"
        } else {
            settings.notificationText.ifBlank { "正在同步设备配置与后台服务…" }
        }
        return title to body
    }
}
