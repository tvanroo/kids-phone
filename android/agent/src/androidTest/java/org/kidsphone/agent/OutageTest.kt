package org.kidsphone.agent

import android.app.admin.DevicePolicyManager
import android.content.*
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.content.pm.PackageManager
import androidx.test.platform.app.InstrumentationRegistry
// Android Emulator host loopback alias. Use raw IPv4 bytes to keep DNS out of the test.
import java.net.InetSocketAddress
import java.net.Socket
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

class OutageTest {
    private fun <T> bound(c:Context,component:ComponentName,action:(IBinder)->T):T {
        val target=component.packageName
        check(c.packageManager.checkSignatures(c.packageName,target)==PackageManager.SIGNATURE_MATCH)
        val queue=ArrayBlockingQueue<IBinder>(1)
        val connection=object:ServiceConnection {
            override fun onServiceConnected(name:ComponentName,service:IBinder){
                if(name==component)queue.offer(service)
            }
            override fun onServiceDisconnected(name:ComponentName){}
        }
        check(c.bindService(Intent().setComponent(component),connection,Context.BIND_AUTO_CREATE))
        try {
            val remote=checkNotNull(queue.poll(6,TimeUnit.SECONDS))
            return action(remote)
        } finally { c.unbindService(connection) }
    }

    private fun probe(c:Context,echo:Boolean=false):Int {
        val component=ComponentName("org.kidsphone.launcher.test","org.kidsphone.launcher.OutageProbe")
        return bound(c,component) { remote ->
            val data=Parcel.obtain()
            val reply=Parcel.obtain()
            try {
                data.writeInterfaceToken(component.className)
                check(remote.transact(IBinder.FIRST_CALL_TRANSACTION+(if(echo)1 else 0),data,reply,0))
                reply.readException()
                reply.readInt()
            } finally {
                reply.recycle()
                data.recycle()
            }
        }
    }

    private fun shell(command:String)=android.os.ParcelFileDescriptor.AutoCloseInputStream(
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
    ).bufferedReader().use { it.readText() }

    private fun waitForTask(component:String) {
        val until=android.os.SystemClock.elapsedRealtime()+8000
        do {
            val tasks=shell("dumpsys activity activities")
            if("mLockTaskModeState=LOCKED" in tasks && tasks.lineSequence().any {
                "ResumedActivity" in it && "$component " in it
            })return
            Thread.sleep(100)
        } while(android.os.SystemClock.elapsedRealtime()<until)
        error("Expected locked foreground activity")
    }

    private fun reconnect(c:Context,network:NetworkPolicy,managed:Boolean) {
        val component=ComponentName("org.kidsphone.agent.test","org.kidsphone.agent.TestTunnel\$Control")
        bound(c,component) { remote ->
            fun change(up:Boolean,availability:Boolean=false) {
                val data=Parcel.obtain()
                val reply=Parcel.obtain()
                try {
                    data.writeInterfaceToken(component.className)
                    data.writeBoolean(up)
                    val command=IBinder.FIRST_CALL_TRANSACTION+(if(availability)1 else 0)
                    check(remote.transact(command,data,reply,0))
                    reply.readException()
                } finally { data.recycle();reply.recycle() }
            }
            try {
                for(up in listOf(true,false,true)){
                    change(up)
                    check(probe(c)==2) { "Unexpected direct host traffic during transition" }
                    check(network.setupIntact())
                    agentConnection()
                    // Route publication can follow establish(). Only wait for positive
                    // readiness. A direct connection or a reply after close fails immediately.
                    val end=android.os.SystemClock.elapsedRealtime()+8000
                    var mask=probe(c,echo=true)
                    while(up && mask!=3 && android.os.SystemClock.elapsedRealtime()<end){
                        Thread.sleep(150)
                        mask=probe(c,echo=true)
                    }
                    check(mask==(if(up)3 else 0)) { "Unexpected tunnel response up=$up mask=$mask" }
                    check(probe(c)==2) { "Direct host traffic escaped lockdown" }
                }
            } finally { change(false) }
            val kiosk=KioskSupervisor(c)
            val dpm=c.getSystemService(DevicePolicyManager::class.java)
            val app="org.example.kidsfixture"
            fun available()=dpm.isLockTaskPermitted(app) && !c.packageManager.isPackageSuspended(app)
            val home="org.kidsphone.launcher/.Home"
            val dialer=requireNotNull(c.getSystemService(android.telecom.TelecomManager::class.java).defaultDialerPackage)
            val am=c.getSystemService(android.app.ActivityManager::class.java)
            val samples=java.util.concurrent.atomic.AtomicInteger()
            val stop=java.util.concurrent.atomic.AtomicBoolean()
            val monitor=java.util.concurrent.FutureTask<Unit> {
                while(!stop.get()) {
                    check(am.lockTaskModeState==android.app.ActivityManager.LOCK_TASK_MODE_LOCKED)
                    check(!c.active() && dpm.isLockTaskPermitted(dialer))
                    samples.incrementAndGet()
                    Thread.sleep(50)
                }
            }
            fun verifyReport(expected:String) {
                val status=JSONObject()
                kiosk.report(status)
                for(key in listOf("managed","kiosk","systemGuard","activityGuard"))
                    check(status.getBoolean(key))
                check(!status.getBoolean("lockInterrupted") && !status.getBoolean("parent"))
                check(status.getJSONObject("apps").getString(app)==expected)
            }
            fun awaitCondition(start:Long,label:String,condition:()->Boolean) {
                val end=start+12000L
                while(!condition() && android.os.SystemClock.elapsedRealtime()<end)Thread.sleep(200)
                val elapsed=android.os.SystemClock.elapsedRealtime()-start
                check(condition() && elapsed<=12000L && !c.active())
                InstrumentationRegistry.getInstrumentation().sendStatus(2,android.os.Bundle().apply {
                    putLong(label,elapsed)
                })
            }
            try {
                if(managed) {
                    kiosk.configure(true)
                    c.session(0)
                    check(available())
                    waitForTask(home)
                    shell("am start -W -n $app/android.app.Activity")
                    waitForTask("$app/android.app.Activity")
                    verifyReport("allowed")
                    Thread(monitor,"outage-lock-observer").start()
                }
                val disabledAt=android.os.SystemClock.elapsedRealtime()
                change(false,availability=true)
                val report=JSONObject()
                network.report(report)
                check(!network.setupIntact() && !report.getBoolean("networkSetupMatches"))
                check(report.getBoolean("vpnConfigured") && !report.getBoolean("vpn"))
                check(report.getBoolean("dns"))
                check(probe(c)==2)
                agentConnection()
                if(managed) {
                    // Only observe here. Calling reconcile would mask a missed timer.
                    awaitCondition(disabledAt,"suspendMs") { !dpm.isLockTaskPermitted(app) && c.packageManager.isPackageSuspended(app) }
                    waitForTask(home)
                    verifyReport("suspended")
                    check(dpm.getLockTaskPackages(ComponentName(c,Admin::class.java)).toSet()==
                        setOf(c.packageName,"org.kidsphone.launcher",dialer))
                    val enabledAt=android.os.SystemClock.elapsedRealtime()
                    change(true,availability=true)
                    awaitCondition(enabledAt,"restoreMs") { network.setupIntact() && available() }
                    waitForTask(home)
                    verifyReport("allowed")
                    stop.set(true)
                    monitor.get(2,TimeUnit.SECONDS)
                    check(samples.get()>=10)
                    InstrumentationRegistry.getInstrumentation().sendStatus(2,android.os.Bundle().apply {
                        putInt("lockSamples",samples.get())
                    })
                } else check(network.release().startsWith("Automatic DNS restored"))
            } finally {
                stop.set(true)
                try { change(true,availability=true) } finally {
                    if(managed) {
                        c.session(2)
                        if(c.prefs().getBoolean("managedKiosk",false))kiosk.configure(false)
                    }
                }
            }
        }
    }

    private fun agentConnection(afterBoot:Boolean=false) {
        val endpoint=InetSocketAddress(java.net.InetAddress.getByAddress(byteArrayOf(10, 0, 2, 2)),18468)
        DatagramSocket().use {
            // BOOT_COMPLETED can precede the first route. Only retry a
            // missing route before sending anything. Never retry a denied
            // connection, a dropped packet or an unexpected response.
            val until=android.os.SystemClock.elapsedRealtime()+15000L
            while(true) {
                try {
                    it.connect(endpoint)
                    break
                } catch(failure:java.net.SocketException) {
                    val errno=(failure.cause as? android.system.ErrnoException)?.errno
                    if(!afterBoot || errno!=android.system.OsConstants.ENETUNREACH ||
                        android.os.SystemClock.elapsedRealtime()>=until)throw failure
                    Thread.sleep(250)
                }
            }
            it.soTimeout=2000
            it.send(DatagramPacket(byteArrayOf(65),1))
            val response=DatagramPacket(ByteArray(2),2)
            it.receive(response)
            check(response.length==1 && response.data[0].toInt()==75)
        }
        Socket().use {
            it.connect(endpoint,2000)
            it.soTimeout=2000
            check(it.getInputStream().read()==75)
        }
    }

    @Test fun disconnectedVpn() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("outage")=="disposable")
        check(Build.MODEL.contains("sdk"))
        val target=InstrumentationRegistry.getInstrumentation().targetContext
        check(target.owner() && !target.prefs().contains("hosts") && !target.prefs().getBoolean("managedKiosk",false))
        val phase=InstrumentationRegistry.getArguments().getString("outagePhase","single")
        val managed=phase=="managed"
        if(managed)check(target.prefs().all.isEmpty() &&
            !target.packageManager.isPackageSuspended("org.example.kidsfixture"))
        val c=if(managed)target else object:ContextWrapper(target) {
            override fun getSharedPreferences(name:String,mode:Int)=
                target.getSharedPreferences("outage-fixture-$name",mode)
        }
        val admin=ComponentName(c,Admin::class.java)
        val dpm=c.getSystemService(DevicePolicyManager::class.java)
        val network=NetworkPolicy(c)
        val host="family.cloudflare-dns.com"
        val vpn="org.kidsphone.agent.test"
        val p=JSONObject().put("dns",host).put("vpn",vpn)
        if(managed) {
            p.put("schema",1).put("revision",1).put("numbers",org.json.JSONArray())
                .put("apps",JSONObject().put("org.example.kidsfixture","allow"))
                .put("weekdayStart","00:00").put("weekendStart","00:00").put("end","23:59:59")
            c.applyPolicy(p)
        } else check(c.prefs().edit().putString("policy",p.toString()).commit())
        check(phase in setOf("single","prepare","resume","tunnel","managed"))
        if(phase=="resume"){
            // Inspect traffic before reopening any parent session or applying any policy.
            check(!c.active() && network.setupIntact() && c.prefs().contains("networkChange"))
            agentConnection(afterBoot=true)
            check(network.setupIntact() && !c.active())
            check(probe(c)==2) { "Lockdown missing after reboot" }
            c.session(3)
            try {
                check(network.release().startsWith("Automatic DNS restored"))
            } finally { c.session(0) }
            check(dpm.getAlwaysOnVpnPackage(admin)==null)
            check(dpm.getGlobalPrivateDnsMode(admin)==DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC)
            Thread.sleep(1500)
            agentConnection()
            check(probe(c)==1)
            return
        }
        var keepForBoot=false
        c.session(3)
        try {
            if(c.prefs().contains("networkChange"))network.release()
            check(dpm.getAlwaysOnVpnPackage(admin)==null)
            agentConnection()
            val first=probe(c)
            check(first==1) { "Initial ordinary connection failed $first" }
            // A non-VPN package must fail before DNS changes or a recovery journal is written.
            val ordinary="org.kidsphone.launcher.test"
            val otherPolicy=JSONObject(p.toString()).put("vpn",ordinary)
            try {
                check(c.prefs().edit().putString("policy",otherPolicy.toString()).commit())
                check(network.apply(host,ordinary).startsWith("VPN unavailable"))
                check(!c.prefs().contains("networkChange"))
                check(dpm.getGlobalPrivateDnsMode(admin)==DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC)
                check(dpm.getAlwaysOnVpnPackage(admin)==null)
            } finally { check(c.prefs().edit().putString("policy",p.toString()).commit()) }
            val outcome=network.apply(host,vpn)
            check(outcome.startsWith("Network settings verified")) { outcome }
            val report=JSONObject()
            network.report(report)
            check(network.setupIntact())
            check(report.getBoolean("vpnConfigured") && report.getBoolean("networkJournal"))
            check(report.getBoolean("vpn") && report.getBoolean("dns"))
            // A conflicting DNS setting must not cause VPN lockdown to be released first.
            val saved=requireNotNull(c.prefs().getString("networkChange",null))
            try {
                val other=JSONObject(saved).put("dns","example.invalid")
                check(c.prefs().edit().putString("networkChange",other.toString()).commit())
                check(!network.setupIntact())
                check(network.release().startsWith("Network settings changed"))
                val unchanged=JSONObject()
                network.report(unchanged)
                check(unchanged.getBoolean("vpn") && unchanged.getBoolean("dns"))
            } finally { check(c.prefs().edit().putString("networkChange",saved).commit()) }
            Thread.sleep(1500)
            repeat(3) {
                agentConnection()
                check(probe(c)==2) { "Ordinary connection not confirmed blocked" }
            }
            if(phase=="tunnel" || managed)reconnect(c,network,managed)
            keepForBoot=phase=="prepare"
        } finally {
            try {
                if(!keepForBoot && c.prefs().contains("networkChange"))network.release()
            } finally { c.session(0) }
        }
        if(keepForBoot)return
        check(dpm.getAlwaysOnVpnPackage(admin)==null)
        check(dpm.getGlobalPrivateDnsMode(admin)==DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC)
        Thread.sleep(1500)
        agentConnection()
        check(probe(c)==1) { "Ordinary connection did not recover" }
    }
}
