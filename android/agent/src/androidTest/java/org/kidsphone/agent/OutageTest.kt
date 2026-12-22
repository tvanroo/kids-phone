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

    private fun reconnect(c:Context,network:NetworkPolicy) {
        val component=ComponentName("org.kidsphone.agent.test","org.kidsphone.agent.TestTunnel\$Control")
        bound(c,component) { remote ->
            fun change(up:Boolean) {
                val data=Parcel.obtain()
                val reply=Parcel.obtain()
                try {
                    data.writeInterfaceToken(component.className)
                    data.writeBoolean(up)
                    check(remote.transact(IBinder.FIRST_CALL_TRANSACTION,data,reply,0))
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
        }
    }

    private fun agentConnection() {
        val endpoint=InetSocketAddress(java.net.InetAddress.getByAddress(byteArrayOf(10, 0, 2, 2)),18468)
        DatagramSocket().use {
            it.connect(endpoint)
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
        val c=object:ContextWrapper(target) {
            override fun getSharedPreferences(name:String,mode:Int)=
                target.getSharedPreferences("outage-fixture-$name",mode)
        }
        val admin=ComponentName(c,Admin::class.java)
        val dpm=c.getSystemService(DevicePolicyManager::class.java)
        val network=NetworkPolicy(c)
        val host="family.cloudflare-dns.com"
        val vpn="org.kidsphone.agent.test"
        val p=JSONObject().put("dns",host).put("vpn",vpn)
        check(c.prefs().edit().putString("policy",p.toString()).commit())
        val phase=InstrumentationRegistry.getArguments().getString("outagePhase","single")
        check(phase in setOf("single","prepare","resume","tunnel"))
        if(phase=="resume"){
            // Inspect traffic before reopening any parent session or applying any policy.
            check(!c.active() && network.setupIntact() && c.prefs().contains("networkChange"))
            agentConnection()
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
            if(phase=="tunnel")reconnect(c,network)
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
