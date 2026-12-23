package org.kidsphone.agent

import org.kidsphone.ContactNumber
import org.kidsphone.scheduleBreaks
import org.kidsphone.appMinutes
import org.kidsphone.schoolAccess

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
private fun Context.rawPolicy()=JSONObject(prefs().getString("policy","{}")!!)
private fun Context.cachedStudio()=prefs().getString("studio",null)?.let { JSONObject(it) }
fun Context.policy()=rawPolicy().projectStudio(cachedStudio())

// Only for preparing the local kiosk. Temporary periods cannot revoke
// Everyday preparation. Active access still uses policy() on each check.
internal fun Context.preparationPolicy()=rawPolicy().projectStudio(cachedStudio(),now=null)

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
        c.enforceCallingPermission("org.kidsphone.POLICY","Restricted")
        check(callingPackage=="org.kidsphone.launcher")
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
        check(method=="read")
        return Bundle().apply {
            val start=c.prefs().getLong("start",0)
            putBoolean("parent",c.active())
            if(arg=="foreground" && !getBoolean("parent")) ContactUpdates.launcherVisible(c)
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
            val country=c.prefs().getString("contactCountry",null)
            val saved=c.prefs().getString("policy","{}")
            val studio=c.prefs().getString("studio",null)
            val current=c.policy()
            if(current.has("optionalApps"))current.put("queuedApps",
                JSONArray(c.prefs().getStringSet("requestedPackages",emptySet()).orEmpty().toList()))
            c.prefs().getString("boundary",null)?.let { current.put("boundary",JSONObject(it)) }
            if(c.prefs().contains("addressBook"))current.put("localDirectory",true)
            c.attachSchedule(current)
            c.attachApp(current)
            if(!getBoolean("parent")) c.attachPause(current)
            if(current.has("textPlan")) {
                val access=c.textAccess(current)
                current.remove("textPlan")
                current.put("localTextAccess",access)
            }
            if(!getBoolean("parent") && current.optBoolean("localDirectory")){
                val names=JSONObject()
                val rows=JSONArray(c.visibleDirectory(current) ?: "[]")
                for(i in 0 until rows.length()){
                    val row=rows.getJSONObject(i)
                    if(!row.optBoolean("pending"))names.put(row.getString("number"),row.getString("name"))
                }
                current.put("localNames",names)
            }
            current.put("contactCountry",country)
            putString("policy",current.toString())
            check(country==c.prefs().getString("contactCountry",null))
            putString("periods",c.smsPeriods(current).toString())
            // A concurrent policy change must not pair old send permissions with new grants.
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

// A launcher upgrade may make an unchanged receive-only rule readable. A
// downgrade must withdraw the grants. No other same-revision edits are allowed.
private fun Context.receiveCapabilityChange(old:JSONObject, next:JSONObject):Boolean {
    if(old.textingMode()!=TextingMode.RECEIVE || next.textingMode()!=TextingMode.RECEIVE ||
        !old.has("approvalPeriods") || !next.has("approvalPeriods"))return false
    val available=next.getJSONArray("numbers").length()>0
    if(available==(old.getJSONArray("numbers").length()>0) || available!=supportsTextingModes())return false
    fun withoutNumbers(policy:JSONObject)=JSONObject(policy.toString()).apply {
        remove("numbers")
        remove("approvalPeriods")
    }.toString()
    return withoutNumbers(old)==withoutNumbers(next)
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
    val numbers=p.getJSONArray("numbers")
    val next=(0 until numbers.length()).map { numbers.getString(it) }.toSet()
    require(next.all { it.matches(Regex("""\+[1-9][0-9]{7,14}""")) })
    val cached=rawPolicy()
    val previousRev=cached.optLong("revision",0)
    if(rev==previousRev) require(cached.toString()==p.toString() || receiveCapabilityChange(cached,p))
    val periods=if(p.has("approvalPeriods")) {
        val supplied=p.getJSONObject("approvalPeriods")
        require(supplied.keys().asSequence().toSet()==next)
        for(number in next) {
            val epoch=supplied.get(number)
            require(epoch is Long && epoch >= (1L shl 51) && epoch < (1L shl 52))
        }
        supplied
    } else {
        // Once the server tracks grants, do not silently downgrade to local guesses.
        require(!cached.has("approvalPeriods"))
        val old=JSONObject(prefs().getString("periods","{}")!!)
        val previous=if(rev-previousRev<=1) old.keys().asSequence().associateWith { old.getLong(it) }
            else emptyMap()
        JSONObject(approvalPeriods(previous,if(p.textingMode().read)next else emptySet(),rev))
    }
    val visiblePeriods=if(p.textingMode().read) periods else JSONObject()
    val edit=prefs().edit().putString("policy",p.toString()).putString("periods",visiblePeriods.toString())
        .putString("boundary",boundary?.toString())
    if(response!=null){
        val studio=response.optJSONObject("studio")
        if(studio!=null)JSONObject(p.toString()).projectStudio(studio)
        if(studio!=null || rev!=previousRev)edit.putString("studio",studio?.toString())
    }
    if(response!=null)edit.putString("textBoundaries",response.optJSONObject("textBoundaries")?.toString())
    if(response?.has("addressBook")==true) {
        val contacts=response.optJSONArray("addressBook")
        edit.putString("addressBook",contacts?.toString())
        val approved=if(contacts==null) emptyList() else (0 until contacts.length()).mapNotNull {
            contacts.getJSONObject(it).takeUnless { row -> row.optBoolean("pending") }?.getString("number")
        }
        edit.putString("contactCountry",ContactNumber.region(response.opt("contactCountry") as? String,approved))
    }
    if(!p.textingMode().send)edit.remove("contactState")
    if(response!=null) stageTime(edit,p,response,started)
    stageTextTimer(edit,p,response,started)
    commitWithPause(edit,p,response,started)
    KioskSupervisor(this).reconcile()
}

// Serialize network exchanges separately so local relocking never waits on HTTPS.
internal val transportLock=Any()
fun Context.restartPairing():String = synchronized(transportLock) {
    check(active() && !prefs().contains("policy"))
    check(prefs().edit().remove("hosts").remove("proof").remove("id").commit())
    "Scan a fresh pairing QR code from your family console."
}
fun Context.sync(qr:String?=null, request:String?=null, timeRequest:String?=null,schedule:String?=null,contact:String?=null,app:String?=null,install:String?=null):String =
    synchronized(transportLock) { exchange(qr,request,timeRequest,schedule=schedule,contact=contact,app=app,install=install) }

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

private fun Context.exchange(qr:String?, request:String?, extra:String?, claim:String?=null, renew:Boolean=false, platform:String?=null,schedule:String?=null,contact:String?=null,app:String?=null,install:String?=null,
                             restoreStart:Long?=null,accountCommand:JSONObject?=null,
                             accountReply:((JSONObject)->Unit)?=null,
                             parentReply:((String,Int,Long)->Unit)?=null):String {
    require(listOfNotNull(qr,request,extra,claim,platform,schedule,contact,app,install,restoreStart).size<=1)
    if(extra!=null && (extra!=timeRequest() || active())) return "Time request expired"
    val pref=prefs()
    val sessionStart=pref.getLong("start",0)
    if(request!=null && pendingRequest()!=request) return "Approval request expired"
    // Confirmation and installation claims accept only their own field and status.
    val regular=!renew && platform==null && claim==null && restoreStart==null
    val message=JSONObject()
    if(regular)message.put("addressBook",true)
    if(regular && qr==null)studioReport()?.let { message.put("studioStatus",it) }
    val suggestion=pref.getString("outgoingContact",null)
    if(regular && suggestion!=null && pref.contains("policy") && !active()) {
        // Persist before trying either endpoint, including for drafts from older builds.
        val draft=JSONObject(suggestion)
        if(!draft.has("submission")) {
            draft.put("submission",randomHex(16))
            check(pref.edit().putString("outgoingContact",draft.toString()).commit())
        }
        message.put("contactSubmission",draft.remove("submission"))
        message.put("suggestContact",draft)
    }
    if(restoreStart!=null)message.put("restoreCode",true)
    if(renew)message.put("renewConfirmation",true)
    if(platform!=null)message.put("platformClaim",platform)
    if(claim!=null)message.put("apkClaim",claim)
    if(qr!=null) {
        require(active() && !pref.contains("hosts"))
        val (hosts,ticket)=runCatching { parsePairingQr(qr) }.getOrElse {
            return "Use the Kids Phone pairing QR for this child. Scan again."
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
    if(contact!=null) {
        val pending=contactState()
        if(active() || pending?.id!=contact || pending.granted) return "Contact request expired"
        message.put("request",contact).put("kind","contact").put("number",pending.number)
    }
    if(app!=null) {
        val pending=appState()
        if(active() || pending?.id!=app || pending.granted || pending.pkg !in requestableApps())
            return "App request expired"
        message.put("request",app).put("kind","app").put("package",pending.pkg)
    }
    // Report the mode and revision from one local projection, before downloading changes.
    val observedPolicy=policy()
    val report=JSONObject().put("installRequests",true).put("appRequests",supportsAppRequests()).put("contactRequests",true).put("scheduleExceptions",supportsExceptions()).put("owner",owner()).put("revision",observedPolicy.optLong("revision",0)).put("agent",packageManager.getPackageInfo(packageName,0).longVersionCode)
    report.put("textingModes",supportsTextingModes())
    val launcher="org.kidsphone.launcher"
    val home=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    packageManager.resolveActivity(home,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.let {
        report.put("home",it.packageName==launcher)
    }
    reportSmsAccess(report)
    runCatching { report.put("launcher",packageManager.getPackageInfo(launcher,0).longVersionCode) }
    report.put("pairedUpdates",supportsPlatformInstall())
    // A mixed pair must not claim launcher support just because the agent is current.
    val features=runCatching {
        packageManager.getApplicationInfo(launcher,android.content.pm.PackageManager.GET_META_DATA).metaData
    }.getOrNull()
    report.put("textPlans",features?.getBoolean("org.kidsphone.textPlans")==true)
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
    if(report.opt("parent")==false && report.opt("textingModes")==true) {
        report.put("agentTexting",observedPolicy.textingMode().name.lowercase())
    }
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
    message.put("status",report)
    // Optional observations must never crowd a sync out of the transport budget.
    message.optJSONObject("studioStatus")?.let {
        if(it.has("checks") && message.toString().toByteArray().size>16384)it.remove("checks")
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
            applyPolicy(data.getJSONObject("policy"),data.optJSONObject("boundary"),data,started)
            if(regular){
                val receipt=pref.edit().putLong("lastPolicySyncAt",System.currentTimeMillis())
                (report.opt("phoneStateAccess") as? Boolean)?.let { receipt.putBoolean("reportedPhoneAccess",it) }
                receipt.apply()
            }
            if(message.has("suggestContact") && data.has("addressBook")) {
                val contacts=data.getJSONArray("addressBook")
                val number=message.getJSONObject("suggestContact").getString("number")
                if(data.optString("contactReceipt")==message.getString("contactSubmission") ||
                    (0 until contacts.length()).any { contacts.getJSONObject(it).getString("number")==number })
                    check(pref.edit().remove("outgoingContact").commit())
            }
            ContactUpdates.received(this,data,i)
            if(pref.getBoolean("accountSupport",false)!=data.optBoolean("accountSupport"))
                pref.edit().putBoolean("accountSupport",data.optBoolean("accountSupport")).apply()
            if(accountReply!=null && active() && pref.getLong("start",0)==sessionStart)accountReply(data)
            updatePlatformApproval(data,started)
            updateInstall(data,started)
            updateApkApproval(data,started)
            updateSchedule(data,started)
            updateContact(data,started)
            updateApp(data,started)
            KioskSupervisor(this).reconcile()
            if(platform!=null)return if(data.optString("platformClaimed")==platform) "Platform claimed" else "Approval unavailable"
            if(claim!=null)return if(data.optString("apkClaimed")==claim) "Approval claimed" else "Approval unavailable"
            val d=data.optJSONObject("decision")
            if(contact!=null) {
                require(d!=null && d.getString("id")==contact && d.getString("kind")=="contact" &&
                    d.getString("device")==id)
                val state=d.getString("state")
                if(state!="pending" && state!="approved") check(pref.edit().remove("contactState").commit())
                return when(state) {
                    "approved" -> if(contactState()?.granted==true) "Contact approved" else "Contact request expired"
                    "pending" -> "Contact request pending"
                    "denied" -> "Contact request declined"
                    "cooldown" -> "Please wait before asking again"
                    "busy" -> "An earlier request is still pending"
                    else -> "Contact request expired"
                }
            }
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
