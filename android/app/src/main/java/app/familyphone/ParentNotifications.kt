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

internal object ParentNotifications {
    const val CHANNEL_ID = "family_requests"
    const val EXTRA_TAB = "open_tab"
    const val TAB_REQUESTS = 2
    private const val WORK_NAME = "family_phone_request_poll"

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

    fun schedulePolling(ctx: Context) {
        if (ParentPrefs.session(ctx) == null) return
        ensureChannel(ctx)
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
            }
        }.fold(
            onSuccess = { Result.success() },
            onFailure = { Result.retry() },
        )
    }
}
