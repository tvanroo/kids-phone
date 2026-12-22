package org.kidsphone.agent

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

class NetworkTest {
    @Test fun automaticToStrictAndBack() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("networkTest")=="yes")
        check(android.os.Build.MODEL.contains("sdk"))
        val target=InstrumentationRegistry.getInstrumentation().targetContext
        val c=object: ContextWrapper(target) {
            override fun getSharedPreferences(name:String,mode:Int) =
                target.getSharedPreferences("network-fixture-$name",mode)
        }
        check(c.owner())
        val dpm=c.getSystemService(DevicePolicyManager::class.java)
        val admin=ComponentName(c,Admin::class.java)
        val host="family.cloudflare-dns.com"
        val p=JSONObject().put("dns",host).put("vpn","")
        check(c.prefs().edit().putString("policy",p.toString()).commit())
        val network=NetworkPolicy(c)
        c.session(0)
        check(runCatching{network.apply(host,"")}.isFailure)
        c.session(5)
        try {
            if(c.prefs().contains("networkChange")) network.release()
            check(dpm.getGlobalPrivateDnsMode(admin)==DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC)
            check(runCatching{network.apply("example.org","")}.isFailure)
            val outcome=network.apply(host,"")
            if(outcome.startsWith("Network setup failed")) {
                check(!c.prefs().contains("networkChange"))
                check(dpm.getGlobalPrivateDnsMode(admin)==DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC)
                error("Provider unavailable, automatic DNS restored")
            }
            check(outcome.startsWith("Network settings verified"))
            val report=JSONObject()
            network.report(report)
            check(network.setupIntact() && report.getBoolean("networkSetupMatches"))
            check(report.getBoolean("dns") && !report.getBoolean("vpn"))
            check(report.getBoolean("networkJournal") && !report.getBoolean("vpnConfigured"))
            try {
                val next=JSONObject(p.toString()).put("vpn","org.kidsphone.agent.test")
                check(c.prefs().edit().putString("policy",next.toString()).commit())
                check(!network.setupIntact())
            } finally {
                check(c.prefs().edit().putString("policy",p.toString()).commit())
            }
            check(network.setupIntact())
            // Simulate a mismatch in the local fixture without touching a second provider.
            val saved=requireNotNull(c.prefs().getString("networkChange",null))
            try {
                val other=JSONObject(saved).put("dns","example.invalid")
                check(c.prefs().edit().putString("networkChange",other.toString()).commit())
                check(!network.setupIntact())
                check(network.release().startsWith("Network settings changed"))
                check(c.prefs().contains("networkChange"))
                val after=JSONObject()
                network.report(after)
                check(!after.getBoolean("networkSetupMatches"))
                check(after.getBoolean("dns") && dpm.getGlobalPrivateDnsHost(admin)==host)
            } finally {
                check(c.prefs().edit().putString("networkChange",saved).commit())
            }
            val guards=KioskGuards(c)
            try {
                check(guards.enforce())
                check(network.release().startsWith("Restore incomplete"))
                check(guards.systemGuard() && dpm.getGlobalPrivateDnsHost(admin)==host)
            } finally { check(guards.restore()) }
        } finally {
            if(c.prefs().contains("networkChange")) network.release()
            c.session(0)
        }
        check(dpm.getGlobalPrivateDnsMode(admin)==DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC)
        val restored=JSONObject()
        network.report(restored)
        check(!restored.has("networkSetupMatches"))
        check(!restored.getBoolean("networkJournal") && !restored.getBoolean("dns"))
    }
}
