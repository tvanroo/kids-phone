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

// Never replay a parent unlock or install request. Report a changed revision
// once so the dashboard can distinguish receipt from a pending change.
private fun Context.catchUp():Boolean {
    if(!paired())return true
    return runCatching {
        val before=policy().getLong("revision")
        val result=sync()
        if(!result.startsWith("Received policy"))return@runCatching false
        before==policy().getLong("revision") || sync().startsWith("Received policy")
    }.getOrDefault(false)
}

class AgentApplication:Application(){
    override fun onCreate(){
        super.onCreate()
        // Android keeps the periodic job when this process is absent.
        runCatching { ReconnectSync(this).start() }
    }
}

/** One callback for the process. Coalesce rapid Wi-Fi and cellular handoffs. */
internal class ReconnectSync(private val app:Context):ConnectivityManager.NetworkCallback(){
    private val main=Handler(Looper.getMainLooper())
    private val networks=app.getSystemService(ConnectivityManager::class.java)
    private var current:Network?=null
    private var nextAttempt=0L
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
            automaticWorker.execute {
                val ok=app.catchUp()
                main.post {
                    running=false
                    if(!ok && current!=null && !main.hasCallbacks(this)){
                        // A network may become available before its route to HA.
                        if(retries<3)main.postDelayed(this,30000L shl retries++)
                    }
                }
            }
        }
    }
    private var retries=0
    fun start()=networks.registerDefaultNetworkCallback(this,main)
    override fun onAvailable(network:Network){
        current=network
        retries=0
        main.removeCallbacks(checkNetwork)
        if(app.paired())main.postDelayed(checkNetwork,2000L)
    }
    override fun onLost(network:Network){
        if(current==network){
            current=null
            main.removeCallbacks(checkNetwork)
        }
    }
}

class SyncJob:JobService(){
    private var active:JobParameters?=null
    override fun onStartJob(params:JobParameters):Boolean {
        if(!paired())return false
        active=params
        automaticWorker.execute {
            val ok=applicationContext.catchUp()
            mainExecutor.execute {
                if(active===params){
                    active=null
                    jobFinished(params,!ok)
                }
            }
        }
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean {
        if(active===params)active=null
        return true
    }
}
