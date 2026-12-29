package org.kidsphone.agent

import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.Executors

private const val PERIODIC = 72
private const val RECOVERY = 73
private val automaticWorker = Executors.newSingleThreadExecutor()

internal fun Context.ensurePeriodicSync() {
    val jobs=getSystemService(JobScheduler::class.java)
    // Replacing a periodic job on every Activity creation resets its window.
    if(jobs.getPendingJob(PERIODIC)==null){
        jobs.schedule(JobInfo.Builder(PERIODIC,ComponentName(this,SyncJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
            .setPeriodic(15*60*1000L).build())
    }
}

private fun Context.paired()=prefs().run { contains("policy") && contains("hosts") && contains("proof") }

// Keep a single network wait across process eviction or reboot. No credentials
// or policy data belong in JobScheduler.
private fun Context.waitForNetwork(){
    if(!paired())return
    val jobs=getSystemService(JobScheduler::class.java)
    if(jobs.getPendingJob(RECOVERY)==null){
        jobs.schedule(JobInfo.Builder(RECOVERY,ComponentName(this,SyncJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
            .build())
    }
}

// Called under the kiosk monitor. Never perform transport work on that lock.
// Remember the last applied period across process death. A new server revision
// already has its own acknowledgement, so compare only within one revision.
internal fun Context.recordPeriod(projection:org.json.JSONObject,parent:Boolean){
    val store=prefs()
    if(!projection.has("currentPeriod") || !paired())return
    val period=projection.getString("currentPeriod")
    val revision=projection.getLong("revision")
    val previous=store.getString("appliedPeriod",null)
    val previousRevision=store.getLong("appliedPeriodRevision",-1)
    val wasParent=store.getBoolean("appliedPeriodParent",false)
    if(previousRevision==revision && previous==period && wasParent==parent)return
    store.edit().putString("appliedPeriod",period).putLong("appliedPeriodRevision",revision)
        .putBoolean("appliedPeriodParent",parent).apply()
    if(parent || previousRevision!=revision || previous==null)return
    val app=applicationContext
    val trigger=SystemClock.elapsedRealtimeNanos()
    automaticWorker.execute {
        if(!app.paired() || app.active() || !app.prefs().getBoolean("managedKiosk",false))return@execute
        if(!app.refreshSince(trigger))runCatching { app.waitForNetwork() }
    }
}

// Compare with the acknowledged report across process death on permission
// revocation. Home polls frequently, so allow one request and bound retries.
private object PhoneReport {
    private var pending=false
    private var retryAfter=0L

    @Synchronized fun check(app:Context, granted:Boolean) {
        val now=SystemClock.elapsedRealtime()
        if(pending || now<retryAfter || !app.paired())return
        val prefs=app.prefs()
        if(prefs.getBoolean("reportedPhoneAccess",!granted)==granted)return
        pending=true
        val trigger=SystemClock.elapsedRealtimeNanos()
        automaticWorker.execute {
            var failed=false
            try {
                if(app.paired() && !app.active() && prefs.getBoolean("managedKiosk",false) &&
                    prefs.getBoolean("reportedPhoneAccess",!granted)!=app.phoneStateAccess()){
                    failed=!app.refreshSince(trigger)
                    if(failed)runCatching { app.waitForNetwork() }
                }
            } finally {
                synchronized(this){
                    pending=false
                    if(failed)retryAfter=SystemClock.elapsedRealtime()+30000
                }
            }
        }
    }
}

internal fun Context.checkPhoneReport(granted:Boolean)=PhoneReport.check(applicationContext,granted)

// The first download reported the pre-enrollment revision. Send the saved
// revision without keeping the pairing code visible during network retries.
internal fun Context.reportEnrollment(){
    val app=applicationContext
    val trigger=SystemClock.elapsedRealtimeNanos()
    automaticWorker.execute {
        if(!app.refreshSince(trigger))runCatching { app.waitForNetwork() }
    }
}

// Accessed only by automaticWorker. A job and a callback can arrive together.
// Only share a receipt if the request started after the triggering event.
private var lastSuccess=-1L
private fun Context.refreshSince(trigger:Long):Boolean {
    if(!paired() || lastSuccess>=trigger)return true
    val started=SystemClock.elapsedRealtimeNanos()
    if(!catchUp())return false
    lastSuccess=started
    return true
}

// A confirmation can itself deliver a newer revision. Only a stable exchange
// confirms the last download. Bound the work if a parent keeps editing.
// Never replay a parent unlock or install request.
internal fun Context.catchUp():Boolean {
    if(!paired())return true
    return runCatching {
        repeat(3) {
            val before=policy().getLong("revision")
            if(!sync().startsWith("Received policy"))return@runCatching false
            if(before==policy().getLong("revision"))return@runCatching true
        }
        false
    }.getOrDefault(false)
}

// Once the listener accepts a new stamp, waiting for another change won't
// retry a lost confirmation. Use the existing persisted, network-bound job.
internal fun Context.catchUpFromListener() {
    val before=policy().getLong("revision")
    if(!catchUp() && paired() && policy().getLong("revision")!=before)waitForNetwork()
}

class AgentApplication:Application(){
    override fun onCreate(){
        super.onCreate()
        // KioskBase runs in ":kiosk" for lock-task stack isolation. Never start background
        // sync listeners or cache agent SharedPreferences inside secondary processes.
        if (getProcessName() != packageName) return
        // Android keeps the periodic job when this process is absent.
        runCatching { ReconnectSync(this).start() }
        runCatching { ensurePassiveLocationRegistered(this) }
    }
}

/** One callback for the process. Coalesce rapid Wi-Fi and cellular handoffs. */
internal class ReconnectSync(private val app:Context):ConnectivityManager.NetworkCallback(){
    private val main=Handler(Looper.getMainLooper())
    private val networks=app.getSystemService(ConnectivityManager::class.java)
    private var current:Network?=null
    private var nextAttempt=0L
    private var availableAt=0L
    private var running=false
    private val checkNetwork=object:Runnable {
        override fun run(){
            if(current==null || !app.paired())return
            if(running || SystemClock.elapsedRealtime()<nextAttempt){
                main.postDelayed(this, maxOf(2000L,nextAttempt-SystemClock.elapsedRealtime()))
                return
            }
            running=true
            nextAttempt=SystemClock.elapsedRealtime()+30000
            val trigger=availableAt
            automaticWorker.execute {
                val ok=app.refreshSince(trigger)
                main.post {
                    running=false
                    if(ok && current!=null && trigger==availableAt){
                        app.getSystemService(JobScheduler::class.java).cancel(RECOVERY)
                    }
                    if(!ok && current!=null && !main.hasCallbacks(this)){
                        // A network may become available before its route to HA.
                        if(retries<3)main.postDelayed(this,30000L shl retries++)
                    }
                }
            }
        }
    }
    private var retries=0
    fun start(){
        networks.registerDefaultNetworkCallback(this,main)
        // A cold process can briefly see no route before the first callback.
        // Avoid queuing another job during startup on an already online phone.
        main.postDelayed({
            if(current==null && networks.activeNetwork==null)runCatching { app.waitForNetwork() }
        },1000L)
    }
    override fun onAvailable(network:Network){
        current=network
        availableAt=SystemClock.elapsedRealtimeNanos()
        retries=0
        main.removeCallbacks(checkNetwork)
        if(app.paired())main.postDelayed(checkNetwork,2000L)
    }
    override fun onLost(network:Network){
        if(current==network){
            current=null
            runCatching { app.waitForNetwork() }
            main.removeCallbacks(checkNetwork)
        }
    }
}

class SyncJob:JobService(){
    private val active=java.util.concurrent.ConcurrentHashMap<Int,JobParameters>()
    override fun onStartJob(params:JobParameters):Boolean {
        if(!paired())return false
        val id=params.jobId
        val trigger=SystemClock.elapsedRealtimeNanos()
        active[id]=params
        automaticWorker.execute {
            if(active[id]!==params)return@execute
            val ok=applicationContext.refreshSince(trigger)
            mainExecutor.execute {
                if(active[id]===params){
                    active.remove(id)
                    jobFinished(params,!ok)
                }
            }
        }
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean {
        active.remove(params.jobId)
        return true
    }
}
