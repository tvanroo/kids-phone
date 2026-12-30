package app.familyphone

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

internal data class SchoolAlertMapRoute(
    val tab: Int,
    val focusChild: String,
    val alertId: String,
)

internal fun schoolAlertMapRoute(alert: SchoolAlertItem): SchoolAlertMapRoute = SchoolAlertMapRoute(
    tab = ParentNotifications.TAB_MAP,
    focusChild = alert.child,
    alertId = alert.id,
)

internal object ParentNotifications {
    const val CHANNEL_ID = "family_requests"
    const val CHANNEL_SCHOOL_ALERTS = "school_alerts"
    const val EXTRA_TAB = "open_tab"
    const val EXTRA_FOCUS_CHILD = "focus_child"
    const val EXTRA_ALERT_ID = "alert_id"
    const val EXTRA_NOTIF_ID = "notif_id"
    const val ACTION_DISMISS_SCHOOL_ALERT = "app.familyphone.ACTION_DISMISS_SCHOOL_ALERT"
    const val TAB_MAP = 1
    const val TAB_REQUESTS = 2
    private const val WORK_NAME = "family_phone_request_poll"

    fun schoolAlertNotifId(alertId: String): Int = 20_000 + (alertId.hashCode() and 0x7FFF)

    fun openLiveMapIntent(ctx: Context, alert: SchoolAlertItem): Intent {
        val route = schoolAlertMapRoute(alert)
        return Intent(ctx, ParentConsoleActivity::class.java)
            .putExtra(EXTRA_TAB, route.tab)
            .putExtra(EXTRA_FOCUS_CHILD, route.focusChild)
            .putExtra(EXTRA_ALERT_ID, route.alertId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    fun dismissSchoolAlertIntent(ctx: Context, alertId: String, notifId: Int): Intent =
        Intent(ctx, SchoolAlertActionReceiver::class.java)
            .setAction(ACTION_DISMISS_SCHOOL_ALERT)
            .putExtra(EXTRA_ALERT_ID, alertId)
            .putExtra(EXTRA_NOTIF_ID, notifId)

    fun ensureChannel(ctx: Context) {
        val mgr = ctx.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Family Requests",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Alerts when a child requests extra time, an app, or parent mode."
        }
        mgr.createNotificationChannel(channel)
    }

    fun ensureSchoolAlertChannel(ctx: Context) {
        val mgr = ctx.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_SCHOOL_ALERTS,
            "School Time Alerts",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Alerts when a child's phone is outside their school zone during School Hours."
        }
        mgr.createNotificationChannel(channel)
    }

    fun schedulePolling(ctx: Context) {
        if (ParentPrefs.session(ctx) == null) return
        ensureChannel(ctx)
        ensureSchoolAlertChannel(ctx)
        val req = PeriodicWorkRequestBuilder<RequestPollWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            req,
        )
    }

    fun cancelPolling(ctx: Context) {
        WorkManager.getInstance(ctx).cancelUniqueWork(WORK_NAME)
    }

    fun notifyNewRequests(ctx: Context, state: org.json.JSONObject) {
        val items = ParentApi.parsePendingRequests(state)
        val currentIds = items.map { it.id }.toSet()
        val prev = ParentPrefs.notifiedIds(ctx)
        val freshIds = diffNewRequestIds(currentIds, prev)
        ParentPrefs.saveNotifiedIds(ctx, currentIds)
        if (freshIds.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel(ctx)
        val catalog = ParentApi.parseCatalog(state)
        val nowSec = System.currentTimeMillis() / 1000L
        val intent = Intent(ctx, ParentConsoleActivity::class.java)
            .putExtra(EXTRA_TAB, TAB_REQUESTS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pendingIntent = PendingIntent.getActivity(
            ctx,
            1001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val nm = NotificationManagerCompat.from(ctx)
        items.filter { it.id in freshIds }.forEach { item ->
            val notification = NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(formatRequestTitle(item, catalog))
                .setContentText(formatRequestSubtitle(item, nowSec))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()
            runCatching { nm.notify(item.id.hashCode(), notification) }
        }
    }

    fun notifySchoolAlerts(ctx: Context, state: org.json.JSONObject) {
        val activeAlerts = ParentApi.parseSchoolAlerts(state, activeOnly = true)
        val currentIds = activeAlerts.map { it.id }.toSet()
        val prev = ParentPrefs.notifiedAlertIds(ctx)
        val nm = NotificationManagerCompat.from(ctx)
        // Cancel stale notifications for alerts that were dismissed or resolved elsewhere.
        (prev - currentIds).forEach { staleId ->
            runCatching { nm.cancel(schoolAlertNotifId(staleId)) }
        }
        val freshIds = diffNewSchoolAlertIds(currentIds, prev)
        ParentPrefs.saveNotifiedAlertIds(ctx, currentIds)
        if (freshIds.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureSchoolAlertChannel(ctx)
        activeAlerts.filter { it.id in freshIds }.forEach { alert ->
            val notifId = schoolAlertNotifId(alert.id)
            val openMapPi = PendingIntent.getActivity(
                ctx,
                notifId,
                openLiveMapIntent(ctx, alert),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val dismissPi = PendingIntent.getBroadcast(
                ctx,
                notifId + 100_000,
                dismissSchoolAlertIntent(ctx, alert.id, notifId),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val title = formatSchoolAlertTitle(alert)
            val subtitle = formatSchoolAlertSubtitle(alert)
            val notification = NotificationCompat.Builder(ctx, CHANNEL_SCHOOL_ALERTS)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(title)
                .setContentText(subtitle)
                .setStyle(NotificationCompat.BigTextStyle().bigText(subtitle))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setAutoCancel(true)
                .setContentIntent(openMapPi)
                .addAction(0, "Open Live Map", openMapPi)
                .addAction(0, "Dismiss", dismissPi)
                .build()
            runCatching { nm.notify(notifId, notification) }
        }
    }
}

class RequestPollWorker(
    ctx: Context,
    params: WorkerParameters,
) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (ParentPrefs.session(applicationContext) == null) return@withContext Result.success()
        runCatching {
            val state = ParentApi(applicationContext).read()
            if (!state.optBoolean("signedOut", false)) {
                ParentNotifications.notifyNewRequests(applicationContext, state)
                ParentNotifications.notifySchoolAlerts(applicationContext, state)
            }
        }.fold(
            onSuccess = { Result.success() },
            onFailure = { Result.retry() },
        )
    }
}
