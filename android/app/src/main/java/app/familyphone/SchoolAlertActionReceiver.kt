package app.familyphone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject

class SchoolAlertActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ParentNotifications.ACTION_DISMISS_SCHOOL_ALERT) return
        val alertId = intent.getStringExtra(ParentNotifications.EXTRA_ALERT_ID)?.takeIf { it.isNotBlank() } ?: return
        val notifId = intent.getIntExtra(
            ParentNotifications.EXTRA_NOTIF_ID,
            ParentNotifications.schoolAlertNotifId(alertId),
        )
        runCatching { NotificationManagerCompat.from(context).cancel(notifId) }
        val kept = ParentPrefs.notifiedAlertIds(context) + alertId
        ParentPrefs.saveNotifiedAlertIds(context, kept)

        val appCtx = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                runCatching {
                    ParentApi(appCtx).call("dismissSchoolAlert", null, JSONObject().put("id", alertId))
                }
            } finally {
                pending.finish()
            }
        }.apply {
            isDaemon = true
            start()
        }
    }
}
