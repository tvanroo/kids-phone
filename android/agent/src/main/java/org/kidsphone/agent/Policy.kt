package org.kidsphone.agent

import org.kidsphone.isUnifiedApp
import org.kidsphone.launcherPackage
import org.kidsphone.policyPermission

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.*
import android.net.Uri
import android.os.*
import android.provider.Settings
import java.net.URL
import java.security.SecureRandom
import javax.net.ssl.HttpsURLConnection
import org.json.*
import org.kidsphone.*

class Admin:DeviceAdminReceiver() {
    override fun onLockTaskModeExiting(context:Context, intent:Intent) {
        val pending=goAsync()
        val app=context.applicationContext
        KioskReceiver.worker.execute {
            try {
                // A dead launcher task can uncover an older parent activity.
                // Re-read management and session state after queued changes.
                KioskSupervisor(app).recoverExit()
            } finally { pending.finish() }
        }
    }
}

fun Context.prefs() = getSharedPreferences("private",Context.MODE_PRIVATE)
fun Context.owner() = getSystemService(DevicePolicyManager::class.java).isDeviceOwnerApp(packageName)
fun Context.boot() = Settings.Global.getInt(contentResolver,Settings.Global.BOOT_COUNT,-1)
// A replacement broadcast may arrive after the first access from the new process.
// Bind temporary privileges to this installation, including same-version rebuilds.
private fun Context.agentInstall():String {
    val info=packageManager.getPackageInfo(packageName,0)
    check(info.lastUpdateTime>0)
    return "${info.lastUpdateTime}:$packageCodePath"
}
private fun Context.sameInstall(saved:String?) =
    !saved.isNullOrEmpty() && runCatching { agentInstall()==saved }.getOrDefault(false)

fun Context.active():Boolean = prefs().run {
    parentActive(getLong("start",0), SystemClock.elapsedRealtime(),getInt("minutes",0),getInt("boot",-1),boot()) &&
        sameInstall(getString("sessionInstall",null))
}
fun Context.pendingRequest():String? = prefs().run {
    val id=getString("request",null) ?: return@run null
    if(parentActive(getLong("requestStart",0),SystemClock.elapsedRealtime(),2,
            getInt("requestBoot",-1),boot()) && sameInstall(getString("requestInstall",null))) id else null
}

@Synchronized fun Context.beginRequest():String {
    check(!active() && prefs().contains("policy"))
    pendingRequest()?.let { return it }
    val id=randomHex(16)
    val bootId=boot()
    check(bootId>=0)
    check(prefs().edit().putString("request",id).putInt("requestBoot",bootId)
        .putString("requestInstall",agentInstall()).putLong("requestStart",SystemClock.elapsedRealtime()).commit())
    return id
}

// Serialize the final local grant with online approvals and explicit session exits.
@Synchronized internal fun Context.openOfflineSession(expectedStart:Long) {
    check(!active() && prefs().getLong("start",-1)==expectedStart)
    val minutes=policy().optInt("offlineMinutes",15)
    check(minutes in 1..1440)
    saveSession(minutes,offline=true)
}

@Synchronized fun Context.session(minutes:Int) = saveSession(minutes,offline=false)

// The replacement receiver can run after Home first reopens the provider.
@Synchronized internal fun Context.clearReplacedAccess() {
    val saved=prefs()
    if(saved.getInt("minutes",0)>0 && !sameInstall(saved.getString("sessionInstall",null))) {
        session(0)
    } else if(saved.contains("request") && !sameInstall(saved.getString("requestInstall",null))) {
        check(saved.edit().remove("request").remove("requestBoot").remove("requestStart")
            .remove("requestInstall").commit())
    }
}

@Synchronized internal fun Context.closeInterruptedUpdate(start:Long,bootId:Int) {
    if(start>=0 && bootId>=0 && prefs().getLong("start",-1)==start &&
        prefs().getInt("boot",-1)==bootId && prefs().getInt("minutes",0)>0)
        session(0)
}

private fun Context.saveSession(minutes:Int,offline:Boolean) {
    require(minutes in 0..1440)
    val currentBoot=boot()
    check(minutes==0 || currentBoot>=0)
    val elapsed=SystemClock.elapsedRealtime()
    val edit=prefs().edit().putLong("start",elapsed).putInt("boot",currentBoot).remove("returnedStart").remove("usageClosed")
        .putInt("minutes",minutes).remove("request").remove("requestStart").remove("requestBoot")
        .remove("requestInstall")
    if(minutes>0)edit.putString("sessionInstall",agentInstall()) else edit.remove("sessionInstall")
    if(offline)edit.remove("fails").remove("retry").remove("retryBoot").remove("retryElapsed")
    try {
        check(edit.commit())
        KioskSupervisor(this).reconcile(forceHome = minutes == 0)
    } catch(failure:Exception) {
        // SharedPreferences can update memory before reporting a storage failure.
        runCatching { prefs().edit().putInt("minutes",0).commit() }
        runCatching { KioskSupervisor(this).reconcile(forceHome=true) }
        throw failure
    }
    if(minutes==0 && installPrefs().contains("platformSession")) runCatching { reconcilePlatform() }
}
internal fun Context.rawPolicy()=JSONObject(prefs().getString("policy","{}")!!)
private fun Context.cachedStudio()=prefs().getString("studio",null)?.let { JSONObject(it) }
internal fun Context.activeWeeklyPolicy(nowCal: java.util.Calendar = java.util.Calendar.getInstance()): JSONObject? {
    val raw = prefs().getString("weeklyPolicies", null) ?: return null
    val list = runCatching { JSONArray(raw) }.getOrNull() ?: return null
    if (list.length() == 0) return null
    val today = nowCal.get(java.util.Calendar.DAY_OF_WEEK) - 1 // 0=Sun..6=Sat
    val yesterday = (today + 6) % 7
    val hhmm = "%02d:%02d".format(
        nowCal.get(java.util.Calendar.HOUR_OF_DAY),
        nowCal.get(java.util.Calendar.MINUTE),
    )
    var fallback: JSONObject? = null
    for (i in 0 until list.length()) {
        val pol = list.optJSONObject(i) ?: continue
        if (pol.optBoolean("isDefault", false)) {
            fallback = pol
            continue
        }
        val windows = pol.optJSONArray("windows") ?: continue
        for (w in 0 until windows.length()) {
            val win = windows.optJSONObject(w) ?: continue
            val start = win.optString("start")
            val end = win.optString("end")
            val days = win.optJSONArray("days") ?: continue
            val hasToday = (0 until days.length()).any { days.optInt(it, -1) == today }
            val hasYesterday = (0 until days.length()).any { days.optInt(it, -1) == yesterday }
            val matched = if (start < end) {
                hasToday && hhmm >= start && hhmm < end
            } else {
                (hasToday && hhmm >= start) || (hasYesterday && hhmm < end)
            }
            if (matched) return pol
        }
    }
    return fallback
}

private fun Context.weeklyPolicyBoundaryTimes(): List<String> {
    val raw = prefs().getString("weeklyPolicies", null) ?: return emptyList()
    val list = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    val out = linkedSetOf<String>()
    for (i in 0 until list.length()) {
        val windows = list.optJSONObject(i)?.optJSONArray("windows") ?: continue
        for (w in 0 until windows.length()) {
            val win = windows.optJSONObject(w) ?: continue
            win.optString("start").takeIf { it.matches(Regex("[0-9]{2}:[0-9]{2}")) }?.let { out.add(it) }
            win.optString("end").takeIf { it.matches(Regex("[0-9]{2}:[0-9]{2}")) }?.let { out.add(it) }
        }
    }
    return out.toList()
}

fun Context.policy():JSONObject {
    val projected=rawPolicy().projectStudio(cachedStudio())
    val mode=prefs().getString("playStoreMode",null)
    if(mode in setOf("blocked","quarantine")) projected.put("playStoreMode",mode)
    val savedFmt = prefs().getString("timeFormat", null)?.takeIf { it in setOf("12h", "24h") }
    val effectiveFmt = savedFmt ?: if (isUnifiedApp()) {
        if (android.text.format.DateFormat.is24HourFormat(this)) "24h" else "12h"
    } else null
    if (effectiveFmt != null) projected.put("timeFormat", effectiveFmt)
    activeWeeklyPolicy()?.let { activePol ->
        val nextApps = JSONObject()
        val arr = activePol.optJSONArray("apps") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val pkg = arr.optString(i)
            if (pkg.isNotBlank()) nextApps.put(pkg, "allow")
        }
        // Preserve any non-default "ask" or "install" entries from base policy while applying active schedule allowlist.
        val baseApps = projected.optJSONObject("apps")
        if (baseApps != null) {
            val keys = baseApps.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                val v = baseApps.optString(pkg)
                if (!nextApps.has(pkg) && v in setOf("ask", "install")) nextApps.put(pkg, v)
            }
        }
        projected.put("apps", nextApps)
        projected.put("activePolicyName", activePol.optString("name"))
        // Weekly policies own the 24/7 app schedule (Everyday / School Hours / Bedtime);
        // keep legacy preset weekdayStart=15:00 / end=20:30 from pausing allowed apps.
        if (projected.has("weekdayStart")) projected.put("weekdayStart", "00:00")
        if (projected.has("weekendStart")) projected.put("weekendStart", "00:00")
        if (projected.has("end")) projected.put("end", "23:59")
        val boundaries = weeklyPolicyBoundaryTimes()
        if (boundaries.isNotEmpty()) {
            projected.put("weeklyPolicyBoundaries", JSONArray(boundaries))
        }
    }
    return projected
}

// Only for preparing the local kiosk. Temporary periods cannot revoke
// Everyday preparation. Active access still uses policy() on each check.
internal fun Context.preparationPolicy(): JSONObject {
    val projected = rawPolicy().projectStudio(cachedStudio(), now = null)
    val rawWeekly = prefs().getString("weeklyPolicies", null)
    if (!rawWeekly.isNullOrBlank()) {
        runCatching { JSONArray(rawWeekly) }.getOrNull()?.let { arr ->
            val scheduled = linkedSetOf<String>()
            val existing = projected.optJSONArray("scheduledApps")
            if (existing != null) {
                for (i in 0 until existing.length()) {
                    existing.optString(i).takeIf { it.isNotBlank() }?.let { scheduled.add(it) }
                }
            }
            for (i in 0 until arr.length()) {
                val apps = arr.optJSONObject(i)?.optJSONArray("apps") ?: continue
                for (j in 0 until apps.length()) {
                    apps.optString(j).takeIf { it.isNotBlank() }?.let { scheduled.add(it) }
                }
            }
            if (scheduled.isNotEmpty()) {
                projected.put("scheduledApps", JSONArray(scheduled.toList()))
            }
        }
    }
    return projected
}

internal fun Context.friendlyDeviceModel(): String {
    val custom = runCatching {
        Settings.Global.getString(contentResolver, "device_name")
    }.getOrNull()?.trim().orEmpty()
    if (custom.isNotBlank() && custom.length <= 48) return custom
    val mfg = Build.MANUFACTURER.orEmpty().trim()
    val model = Build.MODEL.orEmpty().trim()
    val combined = when {
        model.isBlank() -> mfg
        mfg.isBlank() || model.startsWith(mfg, ignoreCase = true) -> model
        else -> "${mfg.replaceFirstChar { it.uppercase() }} $model"
    }.trim()
    return combined.take(48)
}

fun randomHex(bytes:Int)=ByteArray(bytes).also { SecureRandom().nextBytes(it) }.joinToString(""){"%02x".format(it)}

class PolicyProvider:ContentProvider(){
    override fun onCreate():Boolean {
        // Home may bring this process back before Android delivers the backup
        // alarm. Rebuild the in-process timers from persisted deadlines.
        val app=requireNotNull(context).applicationContext
        KioskReceiver.worker.execute {
            runCatching { app.clearReplacedAccess() }
            if(app.prefs().getBoolean("managedKiosk",false)) KioskSupervisor(app).reconcile()
            // Home can restart the process without a boot broadcast or Agent activity.
            runCatching { app.expireInstall(review=true) }
            runCatching { app.reconcilePlatform() }
        }
        return true
    }
    private var torchOff:Runnable?=null
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    @Synchronized private fun torch(c:Context,on:Boolean){
        val manager=c.getSystemService(android.hardware.camera2.CameraManager::class.java)
        val id=manager.cameraIdList.first {
            val info=manager.getCameraCharacteristics(it)
            info.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE)==true &&
                info.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING)==android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
        }
        if(on){
            check(!c.active())
            val controls=c.policy().getJSONArray("childControls")
            check((0 until controls.length()).any { controls.getString(it)=="flashlight" })
        }
        manager.setTorchMode(id,on)
        torchOff?.let { mainHandler.removeCallbacks(it) }
        torchOff=null
        if(on){
            val timeout=Runnable { runCatching { manager.setTorchMode(id,false) } }
            torchOff=timeout
            mainHandler.postDelayed(timeout,120000L)
        }
    }
    override fun call(method:String,arg:String?,extras:Bundle?):Bundle {
        val c=requireNotNull(context)
        val sameProcess=c.isUnifiedApp() && Binder.getCallingUid()==Process.myUid()
        if(!sameProcess) c.enforceCallingPermission(c.policyPermission(),"Restricted")
        check(sameProcess || callingPackage==c.launcherPackage() || (c.isUnifiedApp() && callingPackage==c.packageName))
        if(method=="wifi" || method=="bluetooth"){
            val token=Binder.clearCallingIdentity()
            try { return c.connectionControl(method,extras) }
            finally { Binder.restoreCallingIdentity(token) }
        }
        if(method=="flashlight"){
            torch(c,arg=="on")
            return Bundle().apply { putBoolean("saved",true) }
        }
        if(method=="childTimeout"){
            check(c.owner() && !c.active() && arg in setOf("30000","60000","120000"))
            val controls=c.policy().getJSONArray("childControls")
            check((0 until controls.length()).any { controls.getString(it)=="timeout" })
            c.getSystemService(DevicePolicyManager::class.java).setSystemSetting(ComponentName(c,Admin::class.java),
                Settings.System.SCREEN_OFF_TIMEOUT,requireNotNull(arg))
            return Bundle().apply { putBoolean("saved",true) }
        }
        if(method=="requestOptional"){
            val pkg=requireNotNull(arg)
            check(!c.active() && c.policy().optJSONObject("optionalApps")?.has(pkg)==true)
            val requested=c.prefs().getStringSet("requestedPackages",emptySet()).orEmpty()
            if(pkg !in requested){
                check(c.prefs().edit().putStringSet("requestedPackages",requested+pkg).commit())
                Thread { runCatching { c.sync() } }.start()
            }
            return Bundle().apply { putBoolean("queued",true) }
        }
        if(method=="syncIfStale"){
            val last=c.prefs().getLong("lastPolicySyncAt",0L)
            if(c.prefs().contains("policy") && System.currentTimeMillis()-last>12_000L){
                Thread { runCatching { c.sync() } }.start()
            }
            return Bundle().apply { putBoolean("ok",true) }
        }
        if(method=="forceSync"){
            var msg="Not paired"
            if(c.prefs().contains("policy")){
                val nowMs=System.currentTimeMillis()
                val lastForce=c.prefs().getLong("lastForceSyncAt",0L)
                if(nowMs-lastForce>1500L){
                    c.prefs().edit().putLong("lastForceSyncAt",nowMs).apply()
                    msg=runCatching { c.sync() }.getOrDefault("Sync unavailable")
                } else {
                    msg="Up to date"
                }
            }
            return Bundle().apply {
                putBoolean("ok",true)
                putString("message",msg)
            }
        }
        check(method=="read")
        return Bundle().apply {
            val start=c.prefs().getLong("start",0)
            putBoolean("parent",c.active())
            if(getBoolean("parent")) {
                putLong("parentStart",start)
                putLong("parentDeadline",start+c.prefs().getInt("minutes",0)*60000L)
            }
            putBoolean("owner",c.owner())
            if(getBoolean("owner") && !getBoolean("parent") && c.prefs().getBoolean("managedKiosk",false)){
                val granted=c.phoneStateAccess()
                putBoolean("incomingCallsHidden",!granted)
                if(arg=="foreground")c.checkPhoneReport(granted)
            }
            val saved=c.prefs().getString("policy","{}")
            val studio=c.prefs().getString("studio",null)
            val current=c.policy()
            if(current.has("optionalApps"))current.put("queuedApps",
                JSONArray(c.prefs().getStringSet("requestedPackages",emptySet()).orEmpty().toList()))
            c.prefs().getString("boundary",null)?.let { current.put("boundary",JSONObject(it)) }
            c.attachSchedule(current)
            c.attachApp(current)
            if(!getBoolean("parent")) c.attachPause(current)
            putString("policy",current.toString())
            putString("periods","{}")
            // A concurrent policy change must not pair old session state with new grants.
            check(start==c.prefs().getLong("start",0))
            check(studio==c.prefs().getString("studio",null))
            check(saved==c.prefs().getString("policy","{}") && getBoolean("parent")==c.active())
        }
    }
    override fun query(u:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?)=null
    override fun getType(u:Uri)=null
    override fun insert(u:Uri,v:ContentValues?)=null
    override fun delete(u:Uri,s:String?,a:Array<out String>?)=0
    override fun update(u:Uri,v:ContentValues?,s:String?,a:Array<out String>?)=0
}

@Synchronized fun Context.applyPolicy(p:JSONObject,boundary:JSONObject?=null,
    response:JSONObject?=null,started:Long=SystemClock.elapsedRealtime()){
    require(!p.has("localPause") && !p.has("localPauseDeadline"))
    require(!p.has("localException") && !p.has("localApp") && !p.has("localAppDeadline"))
    p.scheduleBreaks()
    p.appMinutes()
    val rev=p.getLong("revision")
    require(rev>0 && p.optInt("offlineMinutes",15) in 1..1440)
    require(p.getInt("schema")==1 && rev>=policy().optLong("revision",0))
    val cached=rawPolicy()
    val previousRev=cached.optLong("revision",0)
    if(rev==previousRev && !isUnifiedApp()) require(cached.toString()==p.toString())
    val edit=prefs().edit().putString("policy",p.toString()).putString("periods","{}")
        .putString("boundary",boundary?.toString())
        .remove("subscriptionEnded")
    if(response!=null){
        val studio=response.optJSONObject("studio")
        if(studio!=null)JSONObject(p.toString()).projectStudio(studio)
        if(studio!=null || rev!=previousRev)edit.putString("studio",studio?.toString())
    }
    if(response!=null) stageTime(edit,p,response,started)
    commitWithPause(edit,p,response,started)
    runCatching { NetworkPolicy(this).syncManagedDnsWithPolicy() }
    KioskSupervisor(this).reconcile()
}

internal fun Context.releaseAllDeviceOwnerProtections(reason: String) {
    if (!owner()) return
    recordAuditEvent("device_owner_removed", reason, captureLocation = true)
    runCatching { KioskSupervisor(this).configureFromRemote(false) }
    runCatching { NetworkPolicy(this).forceClearAllAdminNetworkState() }
    val dpm = getSystemService(DevicePolicyManager::class.java)
    val admin = ComponentName(this, Admin::class.java)
    runCatching {
        for (rule in dpm.getUserRestrictions(admin).keySet().toList()) {
            runCatching { dpm.clearUserRestriction(admin, rule) }
        }
    }
    runCatching { dpm.setStatusBarDisabled(admin, false) }
    runCatching { dpm.setKeyguardDisabledFeatures(admin, 0) }
    runCatching { dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_NONE) }
    runCatching {
        @Suppress("DEPRECATION")
        dpm.clearDeviceOwnerApp(packageName)
    }
}

// Serialize network exchanges separately so local relocking never waits on HTTPS.
internal val transportLock=Any()
fun Context.restartPairing():String = synchronized(transportLock) {
    check(active() && !prefs().contains("policy"))
    check(prefs().edit().remove("hosts").remove("proof").remove("id").commit())
    "Scan a fresh pairing QR code from your family console."
}
fun Context.sync(qr:String?=null, request:String?=null, timeRequest:String?=null,schedule:String?=null,app:String?=null,install:String?=null,parentAppRule:Pair<String,String>?=null):String =
    synchronized(transportLock) { exchange(qr,request,timeRequest,schedule=schedule,app=app,install=install,parentAppRule=parentAppRule) }

// Network workers may fetch a decision but cannot switch modes. The approval
// screen finishes this check only while the same interaction is still visible.
internal fun Context.prepareParentAccess(request:String):()->String = synchronized(transportLock) {
    var approval:(()->String)?=null
    val message=exchange(null,request,null,parentReply={ device,minutes,until ->
        approval={ consumeApproval(request,device,minutes,until) }
    })
    approval ?: { message }
}

@Synchronized private fun Context.consumeApproval(request:String,device:String,minutes:Int,until:Long):String {
    if(active() || pendingRequest()!=request || prefs().getString("id",null)!=device ||
        until<=System.currentTimeMillis()/1000 || minutes !in 1..1440 ||
        minutes>policy().optInt("onlineMinutes",0))return "Approval request expired"
    session(minutes)
    return "Parent access granted"
}

internal fun Context.claimPlatform(id:String):Boolean =
    exchange(null,null,null,platform=id)=="Platform claimed"

internal fun Context.claimApk(grant:ApprovedApk):Boolean =
    exchange(null,null,null,grant.id)=="Approval claimed"

// Automatic checks must never issue a new code or follow a restarted enrollment.
// Manual and automatic enrollment checks require the same live parent session.
internal fun Context.syncSetup(start:Long,enrollment:String?):String = synchronized(transportLock) {
    check(active() && prefs().getLong("start",0)==start &&
        enrollment!=null && prefs().getString("id",null)==enrollment &&
        prefs().contains("hosts") && !prefs().contains("policy"))
    val result=exchange(null,null,null)
    if(prefs().contains("policy"))reportEnrollment()
    result
}

internal fun Context.renewConfirmation():String {
    val start=prefs().getLong("start",0)
    check(active())
    return synchronized(transportLock) {
        check(active() && prefs().getLong("start",0)==start &&
            prefs().contains("hosts") && !prefs().contains("policy"))
        exchange(null,null,null,renew=true)
    }
}

internal fun Context.requestRestoreCode():String {
    val start=prefs().getLong("start",0)
    check(active())
    return synchronized(transportLock) {
        check(active() && prefs().getLong("start",0)==start &&
            prefs().contains("hosts") && prefs().contains("policy"))
        exchange(null,null,null,restoreStart=start)
    }
}

internal fun Context.accountExchange(start:Long, command:JSONObject?):JSONObject = synchronized(transportLock) {
    check(active() && prefs().getLong("start",0)==start && prefs().contains("policy"))
    var result:JSONObject?=null
    exchange(null,null,null,accountCommand=command,accountReply={ result=it })
    check(active() && prefs().getLong("start",0)==start)
    requireNotNull(result)
}

private fun Context.applyRemoteDeviceCommands(commands: JSONArray?): Boolean {
    if (commands == null || commands.length() == 0) return false
    val pref = prefs()
    val executed = pref.getStringSet("executedDeviceCommands", emptySet()).orEmpty().toMutableList()
    val pendingAck = pref.getStringSet("ackedDeviceCommands", emptySet()).orEmpty().toMutableSet()
    var ranAny = false
    for (i in 0 until commands.length()) {
        val cmd = commands.optJSONObject(i) ?: continue
        val cmdId = cmd.optString("id")
        val kind = cmd.optString("kind")
        if (cmdId.isBlank() || kind.isBlank()) continue
        if (cmdId in executed) {
            pendingAck += cmdId
            continue
        }
        when (kind) {
            "set_recovery_pin" -> {
                val salt = cmd.optString("salt")
                val verifier = cmd.optString("verifier")
                val isPw = cmd.optBoolean("isPassword", false)
                if (salt.length == 32 && verifier.isNotBlank()) {
                    pref.edit()
                        .putString("salt", salt)
                        .putString("verifier", verifier)
                        .putBoolean("recoveryPassword", isPw)
                        .remove("fails").remove("retryElapsed").remove("retryBoot")
                        .commit()
                    recordAuditEvent("recovery_pin_updated", if (isPw) "password updated" else "PIN updated")
                }
            }
            "unlock_parent_mode" -> {
                val expiresAt = cmd.optLong("expiresAt", 0L)
                val nowSec = System.currentTimeMillis() / 1000L
                if (expiresAt > nowSec) {
                    val mins = ((expiresAt - nowSec + 59L) / 60L).toInt().coerceIn(1, 120)
                    session(mins)
                    recordAuditEvent("online_unlock_approved", "$mins min remote unlock")
                }
            }
            "lock_kids_mode" -> {
                if (owner()) {
                    bootstrapDeviceOwnerGrants()
                    val p = policy()
                    val dns = p.optString("dns")
                    val vpn = p.optString("vpn")
                    if (dns.isNotEmpty() && !pref.contains("networkChange")) {
                        runCatching { NetworkPolicy(this).apply(dns, vpn) }
                    } else if (pref.contains("networkChange")) {
                        runCatching { NetworkPolicy(this).syncManagedDnsWithPolicy() }
                    }
                    pref.edit().remove("lockTaskLost").commit()
                    if (!pref.getBoolean("managedKiosk", false)) {
                        runCatching { KioskSupervisor(this).configureFromRemote(true) }
                    }
                }
                if (active()) {
                    recordAuditEvent("parent_mode_ended", "locked into kids mode")
                    session(0)
                } else if (owner()) {
                    KioskSupervisor(this).reconcile(forceHome = true)
                }
            }
            "release_kiosk" -> {
                if (owner()) {
                    runCatching { KioskSupervisor(this).configureFromRemote(false) }
                }
            }
            "remove_device_owner" -> {
                if (owner()) {
                    releaseAllDeviceOwnerProtections("remote owner release")
                }
            }
            "locate_now" -> {
                runCatching { captureAndQueueLocation(forceFresh = true) }
            }
        }
        executed += cmdId
        pendingAck += cmdId
        ranAny = true
    }
    val trimmedExecuted = executed.takeLast(40).toSet()
    pref.edit()
        .putStringSet("executedDeviceCommands", trimmedExecuted)
        .putStringSet("ackedDeviceCommands", pendingAck)
        .commit()
    return ranAny
}

private fun Context.exchange(qr:String?, request:String?, extra:String?, claim:String?=null, renew:Boolean=false, platform:String?=null,schedule:String?=null,app:String?=null,install:String?=null,
                             restoreStart:Long?=null,accountCommand:JSONObject?=null,
                             accountReply:((JSONObject)->Unit)?=null,
                             parentReply:((String,Int,Long)->Unit)?=null,
                             parentAppRule:Pair<String,String>?=null,
                             isCommandFollowUp:Boolean=false):String {
    require(listOfNotNull(qr,request,extra,claim,platform,schedule,app,install,restoreStart,parentAppRule).size<=1)
    if(extra!=null && (extra!=timeRequest() || active())) return "Time request expired"
    val pref=prefs()
    val sessionStart=pref.getLong("start",0)
    if(request!=null && pendingRequest()!=request) return "Approval request expired"
    // Confirmation and installation claims accept only their own field and status.
    val regular=!renew && platform==null && claim==null && restoreStart==null
    val message=JSONObject()
    if(regular || qr!=null) {
        runCatching { friendlyDeviceModel() }.getOrNull()?.takeIf { it.isNotBlank() }?.let {
            message.put("deviceModel", it)
        }
    }
    if(regular && qr==null)studioReport()?.let { message.put("studioStatus",it) }
    if(restoreStart!=null)message.put("restoreCode",true)
    if(renew)message.put("renewConfirmation",true)
    if(platform!=null)message.put("platformClaim",platform)
    if(claim!=null)message.put("apkClaim",claim)
    if(qr!=null) {
        require(active() && !pref.contains("hosts"))
        val (hosts,ticket)=runCatching { parsePairingQr(qr) }.getOrElse {
            return "Use the Family Phone pairing QR for this child. Scan again."
        }
        val id=randomHex(16)
        message.put("ticket",ticket)
        val proof=DeviceProof.seal(id,randomHex(32))
        check(active() && pref.getLong("start",0)==sessionStart && !pref.contains("hosts"))
        check(pref.edit().putString("hosts",hosts.toString()).putString("id",id)
            .putString("proof",proof).commit())
    }
    val hosts=JSONArray(pref.getString("hosts","[]"))
    val id=pref.getString("id","")!!
    if(request!=null) message.put("request",request).put("kind","unlock")
    if(extra!=null) message.put("request",extra).put("kind","time")
    if(schedule!=null) {
        val pending=scheduleState()
        if(active() || pending?.id!=schedule || pending.granted) return "Schedule request expired"
        message.put("request",schedule).put("kind","schedule").put("scope",pending.scope)
    }
    if(app!=null) {
        val pending=appState()
        if(active() || pending?.id!=app || pending.granted || pending.pkg !in requestableApps())
            return "App request expired"
        message.put("request",app).put("kind","app").put("package",pending.pkg)
    }
    // Report the mode and revision from one local projection, before downloading changes.
    val observedPolicy=policy()
    val report=JSONObject().put("installRequests",true).put("appRequests",supportsAppRequests()).put("scheduleExceptions",supportsExceptions()).put("owner",owner()).put("revision",observedPolicy.optLong("revision",0)).put("agent",packageManager.getPackageInfo(packageName,0).longVersionCode)
    val launcher=launcherPackage()
    val home=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    packageManager.resolveActivity(home,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.let {
        report.put("home",it.packageName==launcher)
    }
    runCatching { report.put("launcher",packageManager.getPackageInfo(launcher,0).longVersionCode) }
    report.put("pairedUpdates",supportsPlatformInstall())
    // A mixed pair must not claim launcher support just because the agent is current.
    val features=runCatching {
        packageManager.getApplicationInfo(launcher,android.content.pm.PackageManager.GET_META_DATA).metaData
    }.getOrNull()
    report.put("scheduleBreaks",features?.getBoolean("org.kidsphone.scheduleBreaks")==true)
    report.put("timeReward",features?.getBoolean("org.kidsphone.timeReward")==true)
    activeReward()?.let { report.put("activeReward",it) }
    report.put("appPause",features?.getBoolean("org.kidsphone.appPause")==true)
    appPause()?.let { report.put("activePause",it.id) }
    report.put("appMinutes",features?.getBoolean("org.kidsphone.appMinutes")==true)
    if(owner() && policy().optJSONObject("school")?.optString("zone").orEmpty().isNotEmpty()) {
        report.put("schoolAccess",schoolAccess(background=true))
    }
    NetworkPolicy(this).report(report)
    KioskSupervisor(this).report(report)
    if(install!=null) {
        val pending=installState()
        if(active() || pending?.id!=install || pending.granted) return "Installation request expired"
        if(report.optJSONObject("apps")?.optString(pending.pkg)!="missing" || pending.pkg !in installChoices()) {
            check(pref.edit().remove("installRequestState").commit())
            return "Installation request unavailable"
        }
        message.put("request",install).put("kind","install").put("package",pending.pkg)
    }
    if(regular && pref.contains("policy") && pref.getBoolean("accountSupport",false))
        runCatching { message.put("accountChecks",accountChecks()) }
    if(accountReply!=null){
        check(active())
        if(!message.has("accountChecks")) {
            check(accountCommand==null)
        }
        message.put("accountParent",true)
        if(accountCommand?.has("shareAccounts")==true)
            message.put("shareAccounts",accountCommand.getJSONArray("shareAccounts"))
        else message.put("accountCommand",accountCommand)
    }
    if(parentAppRule!=null) {
        check(active())
        message.put("parentAppRule", JSONObject()
            .put("package", parentAppRule.first)
            .put("mode", parentAppRule.second))
    }
    message.put("status",report)
    // Optional observations must never crowd a sync out of the transport budget.
    message.optJSONObject("studioStatus")?.let {
        if(it.has("checks") && message.toString().toByteArray().size>16384)it.remove("checks")
    }
    if((regular || parentAppRule!=null) && pref.contains("policy")) {
        message.put("hasPin", pref.contains("verifier"))
        if (pref.contains("verifier")) {
            message.put("pinKind", if (pref.getBoolean("recoveryPassword", false)) "password" else "pin")
        }
        observedPolicy.optString("activePolicyName").takeIf { it.isNotBlank() }?.let {
            message.put("activePolicyName", it)
        }
        val ackedCmds = pref.getStringSet("ackedDeviceCommands", emptySet()).orEmpty()
        if (ackedCmds.isNotEmpty()) {
            message.put("ackedDeviceCommands", JSONArray(ackedCmds.toList()))
        }
        val quarantined=quarantinedAppsMap()
        if(quarantined.length()>0) message.put("quarantinedApps", quarantined)
        val audits=pendingAuditEvents()
        if(audits.length()>0) message.put("auditEvents", audits)
        if (regular) {
            runCatching { captureAndQueueLocation(forceFresh = false) }
            val locBudget = (15200 - message.toString().toByteArray(Charsets.UTF_8).size).coerceAtMost(4000)
            if (locBudget > 128) {
                val locBatch = runCatching { pendingLocationBatch(maxPoints = 60, maxBytes = locBudget) }.getOrNull()
                if (locBatch != null && locBatch.length() > 0) {
                    message.put("locationPoints", locBatch)
                }
            }
        }
        val budget=15200-message.toString().toByteArray(Charsets.UTF_8).size
        if(budget>256) {
            runCatching { buildInstalledAppsPayload(installedLaunchableApps(), budget) }
                .getOrNull()
                ?.takeIf { it.length()>0 }
                ?.let { inst ->
                    message.put("installedApps", inst)
                    val verBudget = 15200 - message.toString().toByteArray(Charsets.UTF_8).size
                    if (verBudget > 256) {
                        runCatching { buildInstalledAppVersionsPayload(inst, quarantined, verBudget) }
                            .getOrNull()
                            ?.takeIf { it.length() > 0 }
                            ?.let { message.put("installedAppVersions", it) }
                    }
                }
        }
    }
    if(hosts.length()==0)return "Unavailable · keeping saved policy"
    if((pref.contains("repairProof") || pref.contains("repairFallback")) && !resumeRepair(id,hosts))
        return "Repair pending. Check your family console. Saved restrictions remain."
    val proof=try {
        DeviceProof.open(id,requireNotNull(pref.getString("proof",null)))
    } catch (_:Exception) {
        // Credential access can be transient. Never replace an enrolled identity automatically.
        return when {
            !active() -> "Sync unavailable. Ask a parent to check setup."
            pref.contains("policy") -> "Phone credential unavailable. Saved restrictions remain. Unlock Android and retry. Keep this phone with a parent if the problem persists."
            else -> "Phone credential unavailable. Unlock Android and retry before restarting pairing."
        }
    }
    var rejected=0
    for(i in 0 until hosts.length()) {
        val started=SystemClock.elapsedRealtime()
        val con=URL(hosts.getString(i)+"/api/kids_phone/sync").openConnection() as HttpsURLConnection
        try {
            con.instanceFollowRedirects=false
            con.connectTimeout=4500
            con.readTimeout=6000
            con.requestMethod="POST"
            con.setRequestProperty("Content-Type","application/json")
            con.setRequestProperty("X-Device",id)
            con.setRequestProperty("X-Device-Proof",proof)
            val body=message.toString().toByteArray()
            con.doOutput=true
            con.setFixedLengthStreamingMode(body.size)
            if(restoreStart!=null && (!active() || pref.getLong("start",0)!=restoreStart))
                return "Parent session ended"
            if(accountReply!=null)check(active() && pref.getLong("start",0)==sessionStart)
            con.outputStream.use{it.write(body)}
            if(restoreStart!=null && con.responseCode==403)
                return "Restore code unavailable. Check the recovery status in your family console."
            if(con.responseCode==403 && !pref.contains("policy")) {
                // An earlier endpoint may have consumed the ticket before its reply was lost.
                rejected++
                continue
            }
            if(con.responseCode!=200) continue
            val data=JSONObject(con.inputStream.bufferedReader().use{it.readText()})
            if(data.optBoolean("releaseKiosk",false) || data.optBoolean("subscriptionEnded",false)) {
                return runCatching { KioskSupervisor(this).releaseForEndedSubscription() }
                    .getOrDefault("Subscription ended · kiosk restrictions released.")
            }
            // A hold is authoritative across both addresses. Never apply a policy,
            // grant or unlock while the recovered server is waiting for verification.
            if(data.has("restoreHold") || restoreStart!=null) {
                val code=data.opt("confirmation") as? String
                if(data.opt("restoreHold")==true && restoreStart!=null &&
                    code!=null && code.matches(Regex("[0-9a-f]{8}")) &&
                    active() && pref.getLong("start",0)==restoreStart)
                    return "Confirm $code for phone "+id.takeLast(8)+" in your family console recovery panel, then sync."
                return if(data.opt("restoreHold")==true)
                    "Restore pending. Keeping saved restrictions. Check your family console."
                else "Restore unavailable. Keeping saved restrictions."
            }
            if(data.optBoolean("pending")) {
                if((qr!=null || renew) && active() && pref.getLong("start",0)==sessionStart && data.has("confirmation"))
                    return "Confirm "+data.getString("confirmation").also { require(it.matches(Regex("[0-9a-f]{8}"))) }
                return "Waiting for confirmation. Unlock parent mode for a replacement code."
            }
            if(message.optJSONObject("status")?.optBoolean("timeReward")!=true) data.remove("timeReward")
            val metaEdit = pref.edit()
            var hasMetaChanges = false
            data.optString("playStoreMode").takeIf { it in setOf("blocked","quarantine") }?.let { mode ->
                metaEdit.putString("playStoreMode", mode)
                hasMetaChanges = true
            }
            data.optJSONArray("weeklyPolicies")?.let { wp ->
                metaEdit.putString("weeklyPolicies", wp.toString())
                hasMetaChanges = true
            }
            data.optString("timeFormat").takeIf { it in setOf("12h", "24h") }?.let { fmt ->
                metaEdit.putString("timeFormat", fmt)
                hasMetaChanges = true
            }
            data.optString("childName").takeIf { it.isNotBlank() }?.let { childName ->
                metaEdit.putString("childName", childName)
                hasMetaChanges = true
            }
            data.optString("planOwner").takeIf { it.isNotBlank() }?.let { planOwner ->
                metaEdit.putString("planOwner", planOwner)
                hasMetaChanges = true
            }
            data.optString("planKind").takeIf { it.isNotBlank() }?.let { planKind ->
                metaEdit.putString("planKind", planKind)
                hasMetaChanges = true
            }
            if (hasMetaChanges) metaEdit.commit()
            val ackedLocAt = data.optLong("ackedLocationAt", 0L)
            if (ackedLocAt > 0L) {
                runCatching { acknowledgeLocationsUpTo(ackedLocAt) }
            }
            pruneQuarantinedApps(policy())
            applyPolicy(data.getJSONObject("policy"),data.optJSONObject("boundary"),data,started)
            ackAuditEvents(data.optJSONArray("ackedAuditIds"))
            data.optJSONArray("clearedDeviceCommands")?.let { cleared ->
                val done = mutableSetOf<String>()
                for (k in 0 until cleared.length()) cleared.optString(k).takeIf { it.isNotBlank() }?.let { done += it }
                if (done.isNotEmpty()) {
                    val rem = pref.getStringSet("ackedDeviceCommands", emptySet()).orEmpty() - done
                    if (rem.isEmpty()) pref.edit().remove("ackedDeviceCommands").commit()
                    else pref.edit().putStringSet("ackedDeviceCommands", rem).commit()
                }
            }
            val ranRemoteCmd = applyRemoteDeviceCommands(data.optJSONArray("deviceCommands"))
            pruneQuarantinedApps(policy())
            handlePendingUninstalls(data.optJSONArray("uninstallPackages"))
            if(regular){
                val receipt=pref.edit().putLong("lastPolicySyncAt",System.currentTimeMillis())
                (report.opt("phoneStateAccess") as? Boolean)?.let { receipt.putBoolean("reportedPhoneAccess",it) }
                receipt.apply()
            }
            if(pref.getBoolean("accountSupport",false)!=data.optBoolean("accountSupport"))
                pref.edit().putBoolean("accountSupport",data.optBoolean("accountSupport")).apply()
            if(accountReply!=null && active() && pref.getLong("start",0)==sessionStart)accountReply(data)
            updatePlatformApproval(data,started)
            updateInstall(data,started)
            updateApkApproval(data,started)
            updateSchedule(data,started)
            updateApp(data,started)
            KioskSupervisor(this).reconcile()
            data.optJSONArray("missingAppIcons")?.takeIf { it.length() > 0 }?.let { missingArr ->
                val hostUrl = hosts.getString(i)
                val missingCopy = JSONArray(missingArr.toString())
                val appCtx = applicationContext
                KioskReceiver.worker.execute {
                    runCatching { appCtx.uploadMissingAppIcons(hostUrl, id, proof, missingCopy) }
                }
            }
            if ((ranRemoteCmd || (ackedLocAt > 0L && hasMoreQueuedLocations())) && !isCommandFollowUp && regular) {
                runCatching { exchange(null, null, null, isCommandFollowUp = true) }
            }
            if(platform!=null)return if(data.optString("platformClaimed")==platform) "Platform claimed" else "Approval unavailable"
            if(claim!=null)return if(data.optString("apkClaimed")==claim) "Approval claimed" else "Approval unavailable"
            val d=data.optJSONObject("decision")
            if(install!=null) {
                require(d!=null && d.getString("id")==install && d.getString("kind")=="install" &&
                    d.getString("device")==id)
                val state=d.getString("state")
                if(state!="pending" && state!="approved") check(pref.edit().remove("installRequestState").commit())
                return when(state) {
                    "approved" -> if(installState()?.granted==true) "Installation request approved" else "Installation request expired"
                    "pending" -> "Installation request pending"
                    "denied" -> "Installation request declined"
                    "cooldown" -> "Please wait before asking again"
                    "busy" -> "An earlier request is still pending"
                    else -> "Installation request expired"
                }
            }
            if(app!=null) {
                require(d!=null && d.getString("id")==app && d.getString("kind")=="app" &&
                    d.getString("device")==id)
                val state=d.getString("state")
                if(state!="pending" && state!="approved") check(pref.edit().remove("appState").commit())
                return when(state) {
                    "approved" -> if(appState()?.granted==true) "App approved" else "App request expired"
                    "pending" -> "App request pending"
                    "denied" -> "App request declined"
                    "cooldown" -> "Please wait before asking again"
                    "busy" -> "An earlier request is still pending"
                    else -> "App request expired"
                }
            }
            if(schedule!=null) {
                require(d!=null && d.getString("id")==schedule && d.getString("kind")=="schedule" &&
                    d.getString("device")==id)
                val state=d.getString("state")
                if(state!="pending" && state!="approved") check(pref.edit().remove("scheduleState").commit())
                return when(state) {
                    "approved" -> if(scheduleState()?.granted==true) "Schedule exception approved" else "Schedule request expired"
                    "pending" -> "Waiting for a parent"
                    "denied" -> "Schedule exception declined"
                    "cooldown" -> "Please wait before asking again"
                    "busy" -> "An earlier request is still pending"
                    else -> "Schedule request expired"
                }
            }
            if(extra!=null){
                require(d!=null && d.getString("id")==extra && d.getString("kind")=="time" &&
                    d.getString("device")==id)
                val state=d.getString("state")
                if(state!="pending") check(pref.edit().remove("timeRequest").commit())
                return when(state){
                    "approved" -> if(extraMinutes()>0) "Extra time approved" else "Time request expired"
                    "pending" -> "Waiting for a parent"
                    "denied" -> "Extra time declined"
                    "cooldown" -> "Please wait before asking again"
                    "busy" -> if(data.has("timeReward")) "Reward started. Sync again for extra time."
                        else "An earlier request is still pending"
                    "disabled" -> "Time requests are off"
                    else -> "Time request expired"
                }
            }
            if(request!=null) {
                require(d!=null && d.getString("id")==request && d.getString("device")==id &&
                    d.getString("kind")=="unlock")
                if(pendingRequest()!=request)return "Approval request expired"
                return when(d.getString("state")){
                    "approved" -> {
                        parentReply?.invoke(id,d.getInt("minutes"),d.getLong("until"))
                        "Approved. Have a parent tap Check approval."
                    }
                    "pending" -> "Waiting for parent approval"
                    "denied","expired" -> {
                        check(pref.edit().remove("request").commit())
                        if(d.getString("state")=="denied") "Parent access declined" else "Approval expired. Request access again."
                    }
                    else -> "Approval request expired"
                }
            }
            if(parentAppRule!=null) {
                val verb = if(parentAppRule.second=="allow") "Approved " else "Removed "
                return verb + parentAppRule.first
            }
            return d?.optString("state") ?: "Received policy "+policy().getLong("revision")
        } catch(e:java.io.IOException) {
            continue
        } finally { con.disconnect() }
    }
    if(!pref.contains("policy")) {
        if(rejected==hosts.length()) {
            if(qr!=null) check(pref.edit().remove("hosts").remove("id").remove("proof").commit())
            return if(qr!=null) "This QR code has expired or was already used. Generate a new QR in your family console and scan again."
            else "Pairing rejected or expired. Sync again or unlock and restart pairing."
        }
        return "Pairing interrupted. Sync again before restarting setup."
    }
    return "Unavailable · keeping saved policy"
}

private fun Context.buildInstalledAppVersionsPayload(
    installedObj: JSONObject,
    quarantinedObj: JSONObject,
    maxBytes: Int,
): JSONObject {
    val out = JSONObject()
    val candidates = linkedSetOf<String>()
    installedObj.keys().forEach { candidates += it }
    quarantinedObj.keys().forEach { candidates += it }
    var used = 26
    for (pkg in candidates) {
        val ver = runCatching { packageManager.getPackageInfo(pkg, 0).longVersionCode }.getOrDefault(0L)
        if (ver <= 0L) continue
        val est = pkg.length + ver.toString().length + 6
        if (used + est > maxBytes) break
        out.put(pkg, ver)
        used += est
    }
    return out
}

private fun Context.encodeLauncherIconWebpBase64(pkg: String): String? = runCatching {
    val drawable = packageManager.getApplicationIcon(pkg)
    val px = 72
    val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, px, px)
    drawable.draw(canvas)
    val out = java.io.ByteArrayOutputStream()
    val fmt = if (Build.VERSION.SDK_INT >= 30) {
        android.graphics.Bitmap.CompressFormat.WEBP_LOSSY
    } else {
        @Suppress("DEPRECATION")
        android.graphics.Bitmap.CompressFormat.WEBP
    }
    if (!bmp.compress(fmt, 82, out)) return@runCatching null
    val bytes = out.toByteArray()
    if (bytes.size !in 16..30000) return@runCatching null
    android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
}.getOrNull()

private fun Context.uploadMissingAppIcons(
    baseHost: String,
    deviceId: String,
    proof: String,
    missingArr: JSONArray,
) {
    val wanted = buildList {
        for (i in 0 until missingArr.length().coerceAtMost(64)) {
            missingArr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
        }
    }
    if (wanted.isEmpty()) return
    for (batch in wanted.chunked(16)) {
        val iconsObj = JSONObject()
        val versionsObj = JSONObject()
        for (pkg in batch) {
            val encoded = encodeLauncherIconWebpBase64(pkg) ?: continue
            iconsObj.put(pkg, encoded)
            val ver = runCatching { packageManager.getPackageInfo(pkg, 0).longVersionCode }.getOrDefault(0L)
            if (ver > 0L) versionsObj.put(pkg, ver)
        }
        if (iconsObj.length() == 0) continue
        val payload = JSONObject()
            .put("appIcons", iconsObj)
            .put("appVersions", versionsObj)
            .toString()
            .toByteArray(Charsets.UTF_8)
        if (payload.size > 250_000) continue
        val con = URL(baseHost.trimEnd('/') + "/api/kids_phone/icons").openConnection() as HttpsURLConnection
        try {
            con.instanceFollowRedirects = false
            con.connectTimeout = 5000
            con.readTimeout = 8000
            con.requestMethod = "POST"
            con.setRequestProperty("Content-Type", "application/json")
            con.setRequestProperty("X-Device", deviceId)
            con.setRequestProperty("X-Device-Proof", proof)
            con.doOutput = true
            con.setFixedLengthStreamingMode(payload.size)
            con.outputStream.use { it.write(payload) }
            con.responseCode
        } catch (_: Exception) {
            return
        } finally {
            con.disconnect()
        }
    }
}
