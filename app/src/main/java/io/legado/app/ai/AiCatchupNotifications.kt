package io.legado.app.ai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import io.legado.app.R
import io.legado.app.ui.ai.AiMemoryActivity

object AiCatchupNotifications {

    private const val CHANNEL_ID = "legado_ai_catchup"
    private const val NOTIFICATION_ID = 41091

    fun foregroundInfo(context: Context, bookUrl: String, bookName: String): ForegroundInfo {
        ensureChannel(context)
        val intent = Intent(context, AiMemoryActivity::class.java).apply {
            putExtra(AiMemoryActivity.EXTRA_BOOK_URL, bookUrl)
            putExtra(AiMemoryActivity.EXTRA_BOOK_NAME, bookName)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ai)
            .setContentTitle(context.getString(R.string.ai_catchup_notification_title))
            .setContentText(context.getString(R.string.ai_catchup_notification_text, bookName))
            .setContentIntent(pendingIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.ai_catchup_notification_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.ai_catchup_notification_channel_desc)
                setShowBadge(false)
            }
        )
    }
}
