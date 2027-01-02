package eu.kanade.tachiyomi.util.devicesync

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.notify
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR

/** Tells the user when the shared relay refuses work, and opens the sync panel when tapped. */
internal object DeviceSyncNotifier {
    const val ACTION_OPEN_DEVICE_SYNC = "eu.kanade.tachiyomi.action.OPEN_DEVICE_SYNC"

    private var shown: String? = null

    fun show(context: Context, error: String) {
        val titleRes = when (error) {
            DeviceSyncEngine.RELAY_DAILY_LIMIT -> MR.strings.device_sync_notification_daily_title
            DeviceSyncEngine.RELAY_BUSY -> MR.strings.device_sync_notification_busy_title
            DeviceSyncEngine.RELAY_AUTH_ERROR -> MR.strings.device_sync_notification_auth_title
            else -> return
        }
        if (shown == error) return
        shown = error
        val intent = Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN_DEVICE_SYNC)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val body = context.stringResource(MR.strings.device_sync_notification_body)
        val notification = NotificationCompat.Builder(context, Notifications.CHANNEL_DEVICE_SYNC)
            .setSmallIcon(R.drawable.ic_ani)
            .setContentTitle(context.stringResource(titleRes))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        context.notify(Notifications.ID_DEVICE_SYNC_LIMIT, notification)
    }

    fun clear(context: Context) {
        if (shown == null) return
        shown = null
        context.cancelNotification(Notifications.ID_DEVICE_SYNC_LIMIT)
    }
}
