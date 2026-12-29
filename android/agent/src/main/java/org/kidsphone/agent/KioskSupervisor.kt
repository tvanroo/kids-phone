package org.kidsphone.agent

import org.kidsphone.isUnifiedApp
import org.kidsphone.launcherPackage

import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.*
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telecom.TelecomManager
import org.json.JSONObject
import org.kidsphone.availableApps
import org.kidsphone.defaultDialPad
import android.os.UserManager
import org.kidsphone.schoolApplies
import org.kidsphone.parentOnly
import java.time.ZonedDateTime
import java.util.concurrent.Executors

private const val PREPARED_ASK="preparedAskApps"

private fun Context.askCandidates():Set<String> {
    val p=policy()
    val apps=p.optJSONObject("apps") ?: return emptySet()
    if(p.appRule()==null || !supportsAppRequests()) return emptySet()
    return apps.keys().asSequence().filter {
        apps.optString(it)=="ask" && !parentOnly(it) && !protectedPackage(it)
    }.toSet()
}

internal fun Context.requestableApps():Set<String> {
    val pause=appPause()
    val candidates=askCandidates().filterNot { pause?.covers(it)==true }.toSet()
    return if(owner()) candidates.intersect(prefs().getStringSet(PREPARED_ASK,emptySet()).orEmpty())
        else candidates
}

internal data class HomeCandidate(
    val packageName:String,
    val className:String,
    val enabled:Boolean,
    val isSystem:Boolean,
    val priority:Int
)

internal fun selectSystemHome(candidates:List<HomeCandidate>,excludedPackage:String):HomeCandidate? =
    candidates
        .filter {
            it.enabled &&
                it.packageName != excludedPackage &&
                it.priority >= 0 &&
                it.className != "com.android.settings.FallbackHome"
        }
        .sortedWith(compareByDescending<HomeCandidate> { it.isSystem }.thenByDescending { it.priority })
        .firstOrNull()

/** Manage only a kiosk explicitly enabled on this phone. Never silently enable new apps. */
class KioskSupervisor internal constructor(
    private val c: Context,
    private val schoolCheck:(JSONObject,ZonedDateTime)->Boolean={ policy,now ->
        c.schoolApplies(policy,now,background=true)
    }
) {
    private val prefs = c.prefs()
    private val dpm = c.getSystemService(DevicePolicyManager::class.java)
    private val admin = ComponentName(c, Admin::class.java)
    private val launcherPkg = c.launcherPackage()
    private val home = ComponentName(launcherPkg, "$LAUNCHER.Home")
    private val baseTask = ComponentName(launcherPkg, "$LAUNCHER.KioskBase")
    private val alarms = c.getSystemService(AlarmManager::class.java)

    private companion object {
        const val LAUNCHER = "org.kidsphone.launcher"
        const val SYSTEM_HOME = "systemHome"
        const val ENABLED = "managedKiosk"
        const val APPROVED = "preparedApps"
        const val REMOVED = "removedPreparedApps"
        const val EXACT = "exactReturn"
        const val BLOCK_FAILED = "appBlockFailure"
        const val GUARD_FAILED = "guardFailure"
        const val LOST = "lockTaskLost"
        const val FAILED = "kioskFailure"
        val monitor = Any()
        val timer = Handler(Looper.getMainLooper())
        var callback: Runnable? = null
        var budgetTimer: Runnable? = null
        var periodTimer: Runnable? = null
        var watchedVpn:String?=null
        var vpnReceiver:KioskReceiver?=null
        val installTimers = mutableMapOf<String,Runnable>()
    }

    // Called under monitor. Filter at Android so unrelated package events
    // never reach the Agent. The normal timer remains the fallback if the
    // process sleeps, dies or cannot register the listener.
    private fun watchVpn(pkg:String?) {
        if(watchedVpn==pkg)return
        val app=c.applicationContext
        vpnReceiver?.let { runCatching { app.unregisterReceiver(it) } }
        watchedVpn=null
        vpnReceiver=null
        if(pkg.isNullOrBlank())return
        val filter=IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
            addDataSchemeSpecificPart(pkg,android.os.PatternMatcher.PATTERN_LITERAL)
        }
        val receiver=KioskReceiver()
        runCatching {
            if(android.os.Build.VERSION.SDK_INT>=33)
                app.registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED)
            else app.registerReceiver(receiver,filter)
            vpnReceiver=receiver
            watchedVpn=pkg
        }
    }

    private fun packages(): Set<String> {
        val policy=c.preparationPolicy()
        val apps = policy.optJSONObject("apps")
        val prepared=policy.optJSONArray("scheduledApps")
        val scheduled=if(prepared==null)emptySet() else (0 until prepared.length()).map { prepared.getString(it) }.toSet()
        if (apps == null && scheduled.isEmpty()) return emptySet()
        val baseAllowed = apps?.keys()?.asSequence()?.filter { apps.optString(it) == "allow" }?.toSet().orEmpty()
        return (baseAllowed + scheduled).filter { !c.parentOnly(it) }.toSet()
    }

    private fun dialerReady(managed:Boolean):Boolean {
        val pkg=c.defaultDialPad()?.`package` ?: return false
        return !c.getSystemService(UserManager::class.java).hasUserRestriction(UserManager.DISALLOW_OUTGOING_CALLS) &&
            (!managed || dpm.isLockTaskPermitted(pkg))
    }

    private fun componentEnabled(component: ComponentName): Boolean {
        return when (c.packageManager.getComponentEnabledSetting(component)) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> false
            else -> runCatching { c.packageManager.getActivityInfo(component, 0).isEnabled }.getOrDefault(false)
        }
    }

    private fun base(): Set<String> {
        check(c.packageManager.checkSignatures(c.packageName, launcherPkg) == PackageManager.SIGNATURE_MATCH)
        check(componentEnabled(home))
        val dialer = requireNotNull(c.getSystemService(TelecomManager::class.java).defaultDialerPackage)
        return setOf(c.packageName, launcherPkg, dialer)
    }

    private fun playStoreAllowlist(): Set<String> {
        if (c.policy().optString("playStoreMode") != "quarantine") return emptySet()
        return PLAY_STORE_PACKAGES.filter { pkg ->
            runCatching { c.packageManager.getApplicationInfo(pkg, 0).enabled }.getOrDefault(false)
        }.toSet()
    }

    private fun systemHelpers(approved: Set<String>): Set<String> {
        if (!c.isUnifiedApp()) return emptySet()
        val candidates = mutableSetOf(
            // Google Play Services, WebView & captive-portal Wi-Fi login
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.google.android.webview",
            "com.android.webview",
            "com.google.android.captiveportallogin",
            "com.android.captiveportallogin",
            "com.samsung.android.captiveportallogin",
            // Runtime permission dialogs, photo/doc pickers & share sheet
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.google.android.providers.media.module",
            "com.android.providers.media.module",
            "com.google.android.documentsui",
            "com.android.documentsui",
            "com.android.intentresolver",
            // Sound / ringtone picker for Clock, Alarms & Phone
            "com.samsung.android.app.soundpicker",
            "com.google.android.soundpicker",
            // Phone, in-call UI, contacts & visual voicemail
            "com.samsung.android.incallui",
            "com.samsung.android.dialer",
            "com.google.android.dialer",
            "com.android.dialer",
            "com.android.server.telecom",
            "com.android.phone",
            "com.samsung.android.app.contacts",
            "com.google.android.contacts",
            "com.android.contacts",
            "com.samsung.vvm",
            "com.samsung.vvm.se",
            "com.tmobile.vvm.application",
            "com.att.mobile.android.vvm",
            "com.motorola.visualvoicemail",
            "com.google.android.apps.voicemail",
        )
        // Active keyboard (IME)
        runCatching {
            android.provider.Settings.Secure.getString(
                c.contentResolver,
                android.provider.Settings.Secure.DEFAULT_INPUT_METHOD,
            )?.substringBefore('/')?.takeIf { it.isNotBlank() }?.let { candidates += it }
        }
        // Dynamic voicemail activity discovery
        for (vmIntent in listOf(
            Intent("android.provider.action.CONFIGURE_VOICEMAIL"),
            Intent(Intent.ACTION_CALL, android.net.Uri.parse("voicemail:")),
        )) {
            runCatching {
                c.packageManager.queryIntentActivities(vmIntent, 0).forEach { info ->
                    info.activityInfo?.packageName?.takeIf { it.isNotBlank() }?.let { candidates += it }
                }
            }
        }
        // Companion dependencies keyed off approved apps
        val cameraPkgs = setOf(
            "com.sec.android.app.camera",
            "com.google.android.GoogleCamera",
            "com.android.camera2",
        )
        if (approved.any { it in cameraPkgs }) {
            candidates += "com.sec.android.gallery3d"
            candidates += "com.google.android.apps.photos"
            candidates += "com.sec.android.mimage.photoretouching"
            candidates += "com.samsung.android.video"
        }
        val messagingPkgs = setOf(
            "com.google.android.apps.messaging",
            "com.samsung.android.messaging",
            "com.android.mms",
        )
        if (approved.any { it in messagingPkgs }) {
            candidates += "com.sec.android.gallery3d"
            candidates += "com.google.android.apps.photos"
            candidates += "com.google.android.ims"
        }
        val policy = c.policy()
        val rules = policy.optJSONObject("apps")
        val playQuarantine = policy.optString("playStoreMode") == "quarantine"
        val appStores = setOf(
            "com.android.vending",
            "com.sec.android.app.samsungapps",
            "com.amazon.venezia",
            "com.huawei.appmarket",
            "com.xiaomi.mipicks",
            "org.fdroid.fdroid",
        )
        val neverAllow = setOf(
            "com.android.settings",
            "com.sec.android.app.launcher",
            "com.google.android.googlequicksearchbox",
            "com.samsung.android.bixby.agent",
            "com.samsung.android.app.cocktailbarservice",
            "com.samsung.android.app.spage",
        )
        return candidates.filter { pkg ->
            pkg !in neverAllow &&
                rules?.optString(pkg) != "block" &&
                (playQuarantine || pkg !in appStores) &&
                runCatching { c.packageManager.getApplicationInfo(pkg, 0).enabled }.getOrDefault(false)
        }.toSet()
    }

    // Android can stop the process and remove all exact alarms on revocation.
    // Arm a distinct inexact operation first. Each delivery rechecks current
    // policy, so a delayed fallback can never replay a previous decision.
    private inner class Deadline(val code:Int, val action:String, val type:Int) {
        private fun operation(suffix:String) = PendingIntent.getBroadcast(c,code,
            Intent(c,KioskReceiver::class.java).setAction(action+suffix),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        fun cancel(){
            alarms.cancel(operation(""))
            alarms.cancel(operation(KioskReceiver.FALLBACK))
            if(type!=AlarmManager.ELAPSED_REALTIME) alarms.cancel(operation(".RECHECK"))
        }

        fun arm(at:Long,backupAt:Long=at,precheck:Boolean=true):Boolean {
            val backup=operation(KioskReceiver.FALLBACK)
            val exact=operation("")
            val wake=type!=AlarmManager.ELAPSED_REALTIME
            if(wake) alarms.setAndAllowWhileIdle(type,backupAt,backup)
            else alarms.set(type,at,backup)
            if(wake) {
                // Inexact delivery can be late. On an awake device restore
                // in-process timers ahead of expiry even if the Agent died.
                // Never wake a sleeping phone for this preliminary check.
                val wall=type==AlarmManager.RTC_WAKEUP
                val now=if(wall)System.currentTimeMillis() else SystemClock.elapsedRealtime()
                val check=operation(".RECHECK")
                val remaining=at-now
                // Continue narrowing the interval until the last few seconds.
                // A cached process can stop running its Handler after an
                // earlier check, even if it remains in the process list.
                if(precheck && remaining>=8000L) alarms.set(
                    if(wall)AlarmManager.RTC else AlarmManager.ELAPSED_REALTIME,
                    now+remaining/2,check)
                else alarms.cancel(check)
            }
            if(exactAccess())try {
                if(wake) alarms.setExactAndAllowWhileIdle(type,at,exact)
                else alarms.setExact(type,at,exact)
                return true
            } catch (_:SecurityException) {
                // Permission changed between checking and scheduling.
            }
            alarms.cancel(exact)
            return false
        }
    }

    private val sessionEnd=Deadline(73,KioskReceiver.END_SESSION,AlarmManager.ELAPSED_REALTIME_WAKEUP)
    private val appCheck=Deadline(74,KioskReceiver.BUDGET,AlarmManager.ELAPSED_REALTIME)
    private val periodChange=Deadline(75,"org.kidsphone.agent.PERIOD_CHANGE",AlarmManager.RTC_WAKEUP)
    private val grantEnd=Deadline(76,"org.kidsphone.agent.GRANT_END",AlarmManager.ELAPSED_REALTIME_WAKEUP)

    // The system installer may cover the Agent past expiry even on ordinary phones.
    // Keep alarm scheduling independent of the kiosk and installer locks.
    internal fun reviewInstallAt(deadline:Long?,single:Boolean=false) = synchronized(installTimers) {
        val action=if(single) KioskReceiver.APK_END else KioskReceiver.INSTALL_END
        val alarm=Deadline(if(single)78 else 77,action,AlarmManager.ELAPSED_REALTIME_WAKEUP)
        installTimers.remove(action)?.let { timer.removeCallbacks(it) }
        if(deadline==null) {
            alarm.cancel()
            return@synchronized
        }
        val app=c.applicationContext
        val task=Runnable {
            KioskReceiver.worker.execute { runCatching { app.reviewInstaller(single) } }
        }
        installTimers[action]=task
        timer.postDelayed(task,(deadline-SystemClock.elapsedRealtime()).coerceAtLeast(0))
        alarm.arm(deadline)
        Unit
    }

    private fun cancel() {
        callback?.let { timer.removeCallbacks(it) }
        callback = null
        sessionEnd.cancel()
    }

    internal fun exactAccess()=runCatching { alarms.canScheduleExactAlarms() }.getOrDefault(false)

    private fun schedule() {
        val deadline = prefs.getLong("start",0) + prefs.getInt("minutes",0)*60000L
        val app = c.applicationContext
        callback?.let { timer.removeCallbacks(it) }
        val task = Runnable { KioskSupervisor(app).reconcileReturn() }
        callback = task
        timer.postDelayed(task, (deadline-SystemClock.elapsedRealtime()).coerceAtLeast(0))
        prefs.edit().putBoolean(EXACT,sessionEnd.arm(deadline)).apply()
    }

    private fun cancelPeriod() {
        periodTimer?.let { timer.removeCallbacks(it) }
        periodTimer=null
        periodChange.cancel()
    }

    // Schedule before reading the active policy so a boundary crossed during
    // reconciliation still triggers a second pass. Never wake for polling.
    private fun schedulePeriod(parent:Boolean) {
        if(parent)return cancelPeriod()
        val now=ZonedDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
        val shared=prefs.getString("studio",null)?.let { JSONObject(it).nextStudioCheck(now) }
        // The regular app check cannot wake a sleeping device. Share the wall
        // alarm with local restrictions, even without any shared periods.
        val prepared=prefs.getStringSet(APPROVED,emptySet()).orEmpty().isNotEmpty() ||
            prefs.getStringSet(PREPARED_ASK,emptySet()).orEmpty().isNotEmpty()
        val closing=if(prepared)now.toInstant().toEpochMilli() +
            org.kidsphone.nextScheduleCheckMillis(c.policy(),now,closingOnly=true) else null
        val next=listOfNotNull(shared,closing).minOrNull()
        if(next==null) return cancelPeriod()
        periodTimer?.let { timer.removeCallbacks(it) }
        periodTimer=null
        // Ordinary hours already have a non-waking app check. Only a shared
        // period needs an additional early check after process loss.
        if(!periodChange.arm(next,precheck=next==shared)){
            val app=c.applicationContext
            val task=Runnable { KioskReceiver.worker.execute { KioskSupervisor(app).reconcile() } }
            periodTimer=task
            timer.postDelayed(task,(next-System.currentTimeMillis()).coerceAtLeast(0))
        }
    }

    private fun cancelBudget() {
        budgetTimer?.let { timer.removeCallbacks(it) }
        budgetTimer=null
        appCheck.cancel()
        grantEnd.cancel()
    }

    // The handler covers a running process. The elapsed alarm survives ordinary process death.
    // Non-wakeup delivery lets the phone sleep during background playback.
    private fun checkAgain(delayMs: Long) {
        val app=c.applicationContext
        val delay=delayMs.coerceIn(1000L,60000L)
        budgetTimer?.let { timer.removeCallbacks(it) }
        val task=Runnable {
            KioskReceiver.worker.execute { KioskSupervisor(app).reconcile() }
        }
        budgetTimer=task
        timer.postDelayed(task,delay)
        val deadline=SystemClock.elapsedRealtime()+delay
        appCheck.arm(deadline)
    }

    private fun armGrant(remaining:Long):Boolean {
        val at=SystemClock.elapsedRealtime()+remaining.coerceAtLeast(1L)
        // Give the inexact fallback room for batching if Android cancels the
        // exact alarm. Early delivery only rechecks current permission and time.
        // On the test devices a batching window of about 75% of the delay
        // puts a fallback requested at 4/7 near expiry. This is a heuristic,
        // never an expiry decision. Avoid repeated early checks near zero.
        val lead=if(remaining>=10000L) remaining*3/7 else 0L
        return grantEnd.arm(at,at-lead)
    }

    private fun eligible(retained:Set<String>,retryProtection:Boolean):Set<String> {
        // Each arm replaces the previous alarm. A recovery poll must never
        // postpone a closer opening, break, pause or temporary grant boundary.
        fun retry(available:Set<String>)=retryProtection || (available.isEmpty() && prefs.contains("studio"))
        fun recheck(available:Set<String>,delay:Long=60000L){
            checkAgain(if(retry(available)) minOf(delay,15000L) else delay)
        }
        if(retained.isEmpty() || c.active()) {
            cancelBudget()
            if(retry(retained) && !c.active())checkAgain(15000L)
            return retained
        }
        return runCatching {
            val now=ZonedDateTime.now()
            val policy=c.policy()
            prefs.getString("boundary",null)?.let { raw ->
                runCatching { JSONObject(raw) }.getOrNull()?.let { policy.put("boundary",it) }
            }
            val untilException=c.attachSchedule(policy)
            val untilApp=c.attachApp(policy)
            val grantDelay=minOf(untilException,untilApp)
            if(grantDelay==Long.MAX_VALUE) grantEnd.cancel()
            else if(!armGrant(grantDelay)) {
                // Permission can disappear between reading the request and arming the alarm.
                c.closeKioskRequests()
                policy.remove("localApp")
                policy.remove("localAppDeadline")
                policy.remove("localException")
            }
            val untilPause=c.attachPause(policy)
            val allowed=retained.intersect(policy.availableApps(now,schoolCheck(policy,now)))
            val untilBoundary=org.kidsphone.nextScheduleCheckMillis(policy,now)
            recheck(allowed,minOf(untilBoundary,untilException,untilApp,untilPause))
            allowed
        }.getOrElse {
            runCatching { recheck(emptySet()) }
            emptySet()
        }
    }

    private fun homeFilter() = IntentFilter(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_HOME)
        addCategory(Intent.CATEGORY_DEFAULT)
    }

    private fun bareHomeFilter() = IntentFilter(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_HOME)
    }

    private fun clearSystemHomePreferred() {
        prefs.getString(SYSTEM_HOME,null)?.let(ComponentName::unflattenFromString)?.let { saved ->
            runCatching { dpm.clearPackagePersistentPreferredActivities(admin,saved.packageName) }
        }
    }

    private fun findSystemHome():ComponentName? {
        prefs.getString(SYSTEM_HOME,null)?.let(ComponentName::unflattenFromString)?.let { saved ->
            if(saved.packageName != launcherPkg && componentEnabled(saved)) {
                return saved
            }
        }
        val query=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val candidates=c.packageManager.queryIntentActivities(query,PackageManager.MATCH_DEFAULT_ONLY).mapNotNull { info ->
            val activity=info.activityInfo ?: return@mapNotNull null
            val isSystem=(activity.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
            HomeCandidate(
                packageName=activity.packageName,
                className=activity.name,
                enabled=activity.enabled,
                isSystem=isSystem,
                priority=info.priority
            )
        }
        val chosen=selectSystemHome(candidates,launcherPkg) ?: return null
        val component=ComponentName(chosen.packageName,chosen.className)
        prefs.edit().putString(SYSTEM_HOME,component.flattenToString()).apply()
        return component
    }

    private fun applyHomeTarget(parent:Boolean) {
        if(parent) {
            val system=findSystemHome()
            runCatching { dpm.clearPackagePersistentPreferredActivities(admin,launcherPkg) }
            if(system != null) {
                runCatching { dpm.addPersistentPreferredActivity(admin,homeFilter(),system) }
                runCatching { dpm.addPersistentPreferredActivity(admin,bareHomeFilter(),system) }
            }
        } else {
            clearSystemHomePreferred()
            dpm.addPersistentPreferredActivity(admin,homeFilter(),home)
            dpm.addPersistentPreferredActivity(admin,bareHomeFilter(),home)
        }
    }

    fun configure(enable: Boolean): String = synchronized(monitor) {
        check(c.owner() && c.active())
        configureInternal(enable, auditReason = "manual parent release")
    }

    internal fun configureFromRemote(enable: Boolean): String = synchronized(monitor) {
        check(c.owner())
        configureInternal(enable, auditReason = "remote parent release")
    }

    private fun configureInternal(enable: Boolean, auditReason: String): String {
        if (!enable) {
            val knownApps = prefs.getStringSet(APPROVED, emptySet()).orEmpty() +
                prefs.getStringSet(REMOVED, emptySet()).orEmpty() + packages()
            check(KioskGuards(c).restore())
            check(AppBlocks(c).apply(emptySet(), knownApps))
            runCatching { c.clearAllQuarantineSuspensions() }
            c.protectRequired(null)
            clearSystemHomePreferred()
            dpm.clearPackagePersistentPreferredActivities(admin,launcherPkg)
            dpm.setLockTaskPackages(admin,emptyArray())
            check(dpm.getLockTaskPackages(admin).isEmpty())
            check(prefs.edit().remove(ENABLED).remove(SYSTEM_HOME).remove(REMOVED).remove(APPROVED).remove(PREPARED_ASK).remove(EXACT).remove(LOST).remove(BLOCK_FAILED).remove(GUARD_FAILED).remove(FAILED).commit())
            cancel()
            cancelBudget()
            cancelPeriod()
            watchVpn(null)
            c.recordAuditEvent("kiosk_released", auditReason, captureLocation = true)
            return "Kiosk restrictions released. Check the default home app."
        }
        if(!dialerReady(false))return "Check the default Phone app and outgoing call restrictions before preparing the kiosk."
        val selected = packages()
        val ask = c.askCandidates()
        val desired = base() + playStoreAllowlist() + systemHelpers(selected) +
            selected.filter { c.policy().optJSONObject("apps")?.optString(it)=="allow" }
        val original = dpm.getLockTaskPackages(admin)
        val existing = prefs.getBoolean(ENABLED,false)
        findSystemHome()
        try {
            dpm.setLockTaskPackages(admin,desired.toTypedArray())
            check(dpm.getLockTaskPackages(admin).toSet()==desired)
            dpm.addPersistentPreferredActivity(admin,homeFilter(),home)
            dpm.addPersistentPreferredActivity(admin,bareHomeFilter(),home)
            check(prefs.edit().putBoolean(ENABLED,true).remove(LOST).putStringSet(APPROVED,selected).putStringSet(PREPARED_ASK,ask).commit())
        } catch (failure: Exception) {
            if (!existing) {
                clearSystemHomePreferred()
                runCatching { dpm.clearPackagePersistentPreferredActivities(admin,launcherPkg) }
            }
            dpm.setLockTaskPackages(admin,original)
            throw failure
        }
        reconcile(forceHome=true)
        return "Kiosk allowlist applied"
    }

    internal fun releaseForEndedSubscription(): String = synchronized(monitor) {
        if (c.owner()) {
            val knownApps = prefs.getStringSet(APPROVED, emptySet()).orEmpty() +
                prefs.getStringSet(REMOVED, emptySet()).orEmpty() + packages()
            runCatching { NetworkPolicy(c).releaseForEndedSubscription() }
            runCatching { KioskGuards(c).restore() }
            runCatching { AppBlocks(c).apply(emptySet(), knownApps) }
            runCatching { c.clearAllQuarantineSuspensions() }
            runCatching { c.protectRequired(null) }
            runCatching { clearSystemHomePreferred() }
            runCatching { dpm.clearPackagePersistentPreferredActivities(admin, launcherPkg) }
            runCatching { dpm.setLockTaskPackages(admin, emptyArray()) }
            runCatching {
                prefs.edit()
                    .remove(ENABLED).remove(SYSTEM_HOME).remove(REMOVED)
                    .remove(APPROVED).remove(PREPARED_ASK).remove(EXACT)
                    .remove(LOST).remove(BLOCK_FAILED).remove(GUARD_FAILED).remove(FAILED)
                    .commit()
            }
            runCatching { cancel() }
            runCatching { cancelBudget() }
            runCatching { cancelPeriod() }
            runCatching { watchVpn(null) }
        }
        prefs.edit().putBoolean("subscriptionEnded", true).apply()
        c.recordAuditEvent("subscription_released", "subscription ended")
        "Subscription ended · kiosk restrictions released."
    }

    internal fun acknowledgeInterruption() = synchronized(monitor) {
        check(c.owner() && c.active())
        if(prefs.contains(LOST)) check(prefs.edit().remove(LOST).commit())
    }

    internal fun recoverExit() = synchronized(monitor) {
        if(!prefs.getBoolean(ENABLED,false) || c.active() || !c.owner()) return@synchronized
        prefs.edit().putBoolean(LOST,true).apply()
        c.recordAuditEvent("kiosk_interrupted", "lock task exited outside parent mode", captureLocation = true)
        reconcile()
    }

    // The timer, backup alarm and boot broadcast can arrive seconds apart. Once the
    // timed return succeeded, still reconcile policy but preserve the locked
    // foreground task. An unlocked phone always takes the normal recovery path.
    internal fun reconcileReturn() = synchronized(monitor) {
        val start=prefs.getLong("start",-1)
        val completed=start>=0 && prefs.getLong("returnedStart",-2)==start &&
            prefs.getInt("boot",-1)==c.boot() && prefs.contains("guardBaseline") &&
            !prefs.getBoolean(FAILED,false) && !prefs.getBoolean(GUARD_FAILED,false)
        reconcile(forceHome=!completed)
    }

    /** Re-read session state for every delivery, including late alarms from an older session. */
    fun reconcile(forceHome:Boolean=false) = synchronized(monitor) {
        runCatching { c.expireInstall() }
        if (!prefs.getBoolean(ENABLED,false)) {
            if (c.owner() && c.active()) {
                runCatching { KioskGuards(c).ensureParentModeUnrestricted() }
                runCatching { AppBlocks(c).apply(emptySet(), packages()) }
                runCatching { c.reconcileQuarantineSuspension(parentMode = true) }
            }
            return@synchronized
        }
        val sessionStart=prefs.getLong("start",-1)
        val result = runCatching {
            check(c.owner())
            val parent=c.active()
            if(parent)schedule() else cancel()
            val periodScheduled=runCatching { schedulePeriod(parent) }.isSuccess
            // A non-allowlisted screen already on the agent's parent task can otherwise
            // resurface when the allowlisted root is reopened, even with the activity guard.
            val am=c.getSystemService(ActivityManager::class.java)
            val clearParentTask=!parent && (forceHome || !prefs.contains("guardBaseline") ||
                am.lockTaskModeState!=ActivityManager.LOCK_TASK_MODE_LOCKED)
            val cleared=!clearParentTask || runCatching {
                val parentRoots=setOf(Main::class.java.name, "app.familyphone.ParentConsoleActivity")
                for(task in c.getSystemService(ActivityManager::class.java).appTasks){
                    if(task.taskInfo?.baseActivity?.className in parentRoots) task.finishAndRemoveTask()
                }
                true
            }.getOrDefault(false)
            val guards=KioskGuards(c)
            val guarded=runCatching {
                if(parent){
                    val ok=guards.restore()
                    if(c.isUnifiedApp()) guards.ensureParentModeUnrestricted()
                    ok
                } else guards.enforce()
            }.getOrDefault(false) && cleared && periodScheduled
            prefs.edit().putBoolean(GUARD_FAILED,!guarded).apply()
            runCatching { applyHomeTarget(parent) }
            runCatching { c.reconcileQuarantineSuspension(parentMode = parent) }
            val old = prefs.getStringSet(APPROVED,emptySet()).orEmpty()
            val retained = if (c.isUnifiedApp()) packages() else old.intersect(packages())
            val essential=base()
            // Keep both preparations separate. Changing ask to allow requires a fresh parent setup.
            val previousAsk=prefs.getStringSet(PREPARED_ASK,emptySet()).orEmpty()
            val ask = if (c.isUnifiedApp()) c.askCandidates() else previousAsk.intersect(c.askCandidates())
            // Keep installed apps suspended when the last assignment disappears.
            // Do not inventory unrelated apps or turn a re-add into an approval.
            val previousRemoved=prefs.getStringSet(REMOVED,emptySet()).orEmpty()
            val projection=c.policy()
            val rules=projection.optJSONObject("apps") ?: JSONObject()
            val removed=((previousRemoved+old+previousAsk)-retained-ask).filterTo(mutableSetOf()) { pkg ->
                val rule=rules.optString(pkg)
                (rule.isEmpty() || (pkg in previousRemoved && rule in setOf("allow","ask","block"))) &&
                    pkg !in essential && !c.protectedPackage(pkg)
            }
            if(retained!=old || ask!=previousAsk || removed!=previousRemoved) {
                check(prefs.edit().putStringSet(APPROVED,retained).putStringSet(PREPARED_ASK,ask)
                    .putStringSet(REMOVED,removed).commit())
            }
            watchVpn(if(!parent && prefs.contains("networkChange"))
                projection.optString("vpn").takeIf { it.isNotEmpty() } else null)
            val networkReady=parent || NetworkPolicy(c).setupIntact()
            val storeApps=playStoreAllowlist()
            val optional=eligible((retained+ask)-essential,!guarded || !networkReady)
            val desired=if(guarded && networkReady) essential+storeApps+systemHelpers(optional)+optional else essential
            val actual = dpm.getLockTaskPackages(admin).toSet()
            if (actual != desired) {
                dpm.setLockTaskPackages(admin,desired.toTypedArray())
                check(dpm.getLockTaskPackages(admin).toSet()==desired)
            }
            val protectionsOk=runCatching { c.protectRequired(if(parent)null else projection) }.isSuccess
            // Removing lock-task access alone leaves the package unsuspended.
            // Keep local approval so the Agent can release its own suspension
            // at reopening. Hidden background apps must remain runnable.
            val paused=((retained+ask)-desired).filterTo(mutableSetOf()) {
                rules.optString(it) in setOf("allow","ask") &&
                    (!networkReady || !c.protectedPackage(it))
            }
            val blocked=if(c.active()) emptySet() else
                paused + removed + rules.keys().asSequence().filter { rules.optString(it)=="block" }.toSet()
            val unblocked=if(c.active()) (retained + ask + old + previousRemoved) else desired
            val complete=runCatching { AppBlocks(c).apply(blocked, unblocked) }.getOrDefault(false)
            prefs.edit().putBoolean(BLOCK_FAILED,!complete || !protectionsOk).apply()
            // Android removes withdrawn lock-task packages. Never foreground Home over a call
            // merely because an unrelated optional app exhausted its budget.
            val locked=am.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED
            val hasBase=componentEnabled(baseTask)
            if(c.active() && locked && hasBase) {
                c.startActivity(Intent("$LAUNCHER.RELEASE").setComponent(baseTask)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
            } else if (!c.active() && (forceHome || !locked)) {
                val route=if(hasBase && !locked) Intent().setComponent(baseTask)
                    else Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setComponent(home)
                val intent=route.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                val options = ActivityOptions.makeBasic().apply { setLockTaskEnabled(true) }
                c.startActivity(intent,options.toBundle())
                if(!parent && guarded && sessionStart>=0 && sessionStart==prefs.getLong("start",-1))
                    prefs.edit().putLong("returnedStart",sessionStart).also { edit ->
                        // Only attest expiry observed on the original boot with a stable clock.
                        val elapsed=SystemClock.elapsedRealtime()
                        val origin=prefs.getLong("usageOrigin",0)
                        val minutes=prefs.getInt("minutes",0)
                        if(minutes in 1..1440 && elapsed-sessionStart>=minutes*60000L &&
                            prefs.getInt("boot",-1)==c.boot() &&
                            System.currentTimeMillis()-elapsed in (origin-2000)..(origin+2000))
                            edit.putLong("usageClosed",sessionStart)
                    }.apply()
            }
            c.recordPeriod(projection,parent)
        }
        prefs.edit().putBoolean(FAILED,result.isFailure).apply()
    }

    fun warning(): String? = when {
        !prefs.getBoolean(ENABLED,false) -> null
        prefs.getBoolean(FAILED,false) -> "Kiosk update failed. Check launcher, owner and dialer."
        !NetworkPolicy(c).setupIntact() -> "Check network settings. Kids apps pause until the saved DNS and VPN setup matches again or a parent restores network settings."
        prefs.getBoolean(GUARD_FAILED,false) -> "Kiosk protections incomplete. Optional apps are paused. Verify the Android restrictions before handoff."
        prefs.getBoolean(BLOCK_FAILED,false) -> "Some app blocks could not be applied or restored. Check app status after sync."
        prefs.getBoolean(LOST,false) -> "Kiosk lock was interrupted. Keep the phone with a parent and review the restrictions."
        c.active() && !prefs.getBoolean(EXACT,false) -> "Android may delay automatic return. End the session before handoff."
        else -> null
    }

    fun report(status:JSONObject) = synchronized(monitor) {
        runCatching {
            AppBlocks(c).report(status,prefs.getBoolean(ENABLED,false) && c.owner(),
                prefs.getStringSet(APPROVED,emptySet()).orEmpty()+prefs.getStringSet(PREPARED_ASK,emptySet()).orEmpty())
        }
        if(c.owner())status.put("exactAlarms",exactAccess()).put("phoneStateAccess",c.phoneStateAccess())
        status.put("locationAccess",c.childLocationGrantState())
        status.put("parent",c.active())
        val managed=prefs.getBoolean(ENABLED,false) && c.owner()
        status.put("managed",managed)
        runCatching { status.put("dialerReady",dialerReady(managed)) }
        if (!prefs.getBoolean(ENABLED,false)) return@synchronized
        runCatching {
            status.put("lockInterrupted",prefs.getBoolean(LOST,false))
            val guards=KioskGuards(c)
            status.put("activityGuard",guards.activityGuard())
            status.put("systemGuard",guards.systemGuard())
        }
        runCatching {
            status.put("kiosk",c.getSystemService(ActivityManager::class.java).lockTaskModeState ==
                ActivityManager.LOCK_TASK_MODE_LOCKED)
        }
        Unit
    }
}

private fun Context.reviewInstaller(single:Boolean) {
    if(single)expireInstall(review=true) else reconcilePlatform()
}

class KioskReceiver : BroadcastReceiver() {
    companion object {
        const val FALLBACK=".FALLBACK"
        const val APK_END="org.kidsphone.agent.APK_END"
        const val INSTALL_END="org.kidsphone.agent.INSTALL_END"
        const val END_SESSION="org.kidsphone.agent.END_SESSION"
        const val BUDGET="org.kidsphone.agent.CHECK_BUDGET"
        internal val worker=Executors.newSingleThreadExecutor()
    }

    override fun onReceive(context: Context, intent: Intent) {
        val pending=goAsync()
        worker.execute {
            try {
                val action=intent.action?.removeSuffix(FALLBACK)?.removeSuffix(".RECHECK")
                if(action==INSTALL_END || action==APK_END) {
                    runCatching { context.reviewInstaller(action==APK_END) }
                    return@execute
                }
                when(intent.action) {
                    Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_BOOT_COMPLETED ->
                        context.expireRequests()
                }
                val returning=intent.action==END_SESSION || intent.action==END_SESSION+FALLBACK
                val home=returning || intent.action==Intent.ACTION_BOOT_COMPLETED ||
                    intent.action==Intent.ACTION_MY_PACKAGE_REPLACED
                if(intent.action==Intent.ACTION_MY_PACKAGE_REPLACED &&
                    context.prefs().getInt("minutes",0)>0) {
                    context.session(0)
                } else if(returning || intent.action==Intent.ACTION_BOOT_COMPLETED) {
                    KioskSupervisor(context.applicationContext).reconcileReturn()
                } else KioskSupervisor(context.applicationContext).reconcile(forceHome=home)
                if(home)runCatching { context.reconcilePlatform() }
            } finally {
                pending.finish()
            }
        }
    }
}
