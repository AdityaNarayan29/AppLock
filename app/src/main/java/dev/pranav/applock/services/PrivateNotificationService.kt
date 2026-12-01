package dev.pranav.applock.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.graphics.drawable.toBitmap
import dev.pranav.applock.R
import dev.pranav.applock.core.utils.appLockRepository
import java.util.concurrent.ConcurrentHashMap

/**
 * Optional "private notifications": for locked apps, the real notification (with the sender and
 * message) is removed and replaced by a plain "New on WhatsApp" one. Chats/groups on the
 * exceptions list keep their normal notifications. Nothing leaves the phone.
 */
class PrivateNotificationService : NotificationListenerService() {

    companion object {
        private const val TAG = "PrivateNotifications"
        private const val CHANNEL_ID = "private_notifications"
        private const val TAG_PREFIX = "private:"
        private val counts = ConcurrentHashMap<String, Int>()

        fun hasAccess(context: Context): Boolean =
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    }

    private val repo by lazy { applicationContext.appLockRepository() }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            if (!repo.isPrivateNotificationsEnabled()) return
            val pkg = sbn.packageName
            if (pkg == packageName || pkg !in repo.getLockedApps()) return

            val n = sbn.notification
            // Leave calls, music, downloads and other ongoing notifications alone
            if (sbn.isOngoing || n.category == Notification.CATEGORY_CALL ||
                (n.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
            ) return

            if (isException(sbn)) return

            val isSummary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0
            if (isSummary) {
                // Removing a group summary also removes its children, so keep it
                // while an exception chat in the same group is still showing.
                val keepsException = activeNotifications.orEmpty().any {
                    it.packageName == pkg && it.groupKey == sbn.groupKey && it.key != sbn.key &&
                            (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 &&
                            isException(it)
                }
                if (!keepsException) cancelNotification(sbn.key)
                return
            }

            cancelNotification(sbn.key)
            val count = counts.merge(pkg, 1, Int::plus) ?: 1
            postPrivate(pkg, count)
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't handle notification", e)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        // Our "New on <app>" notification was opened or swiped away: start counting again
        if (sbn.packageName == packageName && sbn.tag?.startsWith(TAG_PREFIX) == true) {
            counts.remove(sbn.tag.removePrefix(TAG_PREFIX))
        }
    }

    private fun isException(sbn: StatusBarNotification): Boolean {
        val exceptions = repo.getNotificationExceptions().map { it.trim() }.filter { it.isNotEmpty() }
        if (exceptions.isEmpty()) return false
        val e = sbn.notification.extras
        val names = listOf(
            Notification.EXTRA_TITLE,
            Notification.EXTRA_TITLE_BIG,
            Notification.EXTRA_CONVERSATION_TITLE,
            Notification.EXTRA_SUB_TEXT,
        ).mapNotNull { e.getCharSequence(it)?.toString() }
        return exceptions.any { ex -> names.any { it.contains(ex, ignoreCase = true) } }
    }

    private fun postPrivate(pkg: String, count: Int) {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Private notifications", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Shows which locked app has something new, without the message"
                    // The original notification already made its sound; don't ring twice
                    setSound(null, null)
                    enableVibration(false)
                }
            )
        }

        val pm = packageManager
        val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault("an app")
        val icon = runCatching { pm.getApplicationIcon(pkg).toBitmap(128, 128) }.getOrNull()
        val launch = pm.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val tapIntent = launch?.let {
            PendingIntent.getActivity(this, pkg.hashCode(), it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setLargeIcon(icon)
            .setContentTitle("New on $label")
            .setContentText(if (count == 1) "You have a new notification" else "$count new notifications")
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .apply { tapIntent?.let { setContentIntent(it) } }
            .build()

        try {
            nm.notify(TAG_PREFIX + pkg, 1, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification permission missing", e)
        }
    }
}
