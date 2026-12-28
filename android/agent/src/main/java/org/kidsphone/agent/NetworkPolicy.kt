package org.kidsphone.agent

import org.kidsphone.isUnifiedApp
import org.kidsphone.launcherPackage

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.UserManager
import org.json.JSONObject

/** Explicit test-device enrollment. Never claim network filtering based on policy delivery. */
class NetworkPolicy(private val context: Context) {
    private val manager = context.getSystemService(DevicePolicyManager::class.java)
    private val admin = ComponentName(context, Admin::class.java)
    private val prefs = context.prefs()
    private val restrictions = listOf(UserManager.DISALLOW_CONFIG_PRIVATE_DNS, UserManager.DISALLOW_CONFIG_VPN)
    private val journal = "networkChange"
    private val bypass = setOf(context.packageName)

    fun report(status: JSONObject) {
        if (!context.owner()) return
        runCatching {
            val desired = context.policy()
            val vpn = desired.optString("vpn")
            val saved=prefs.contains(journal)
            status.put("networkJournal",saved)
            if(saved)status.put("networkSetupMatches",setupIntact()) else status.remove("networkSetupMatches")
            status.put("vpnConfigured",manager.getAlwaysOnVpnPackage(admin)!=null)
            status.put("dns", dnsMatches(desired.optString("dns")))
            status.put("vpn", vpn.isNotEmpty() && vpnMatches(vpn) && providerAvailable(vpn))
        }
    }

    // Only a local parent setup opts into enforcement. A downloaded policy alone
    // must never take over a phone's network. Never rewrite a conflicting provider.
    internal fun setupIntact():Boolean = runCatching {
        val raw=prefs.getString(journal,null) ?: return true
        val change=JSONObject(raw)
        val desired=context.policy()
        val host=change.getString("dns")
        val vpn=change.getString("vpn")
        host==desired.getString("dns") && vpn==desired.optString("vpn") &&
            dnsMatches(host) && (if(vpn.isEmpty())manager.getAlwaysOnVpnPackage(admin)==null else vpnMatches(vpn) && providerAvailable(vpn))
    }.getOrDefault(false)

    private fun dnsMatches(host:String) =
        host.isNotEmpty() && manager.getGlobalPrivateDnsMode(admin) == DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME &&
            manager.getGlobalPrivateDnsHost(admin) == host &&
            restrictions.all { manager.getUserRestrictions(admin).getBoolean(it) }

    // A saved Android assignment can outlive the service it names. Check
    // availability separately so a broken provider never prevents rollback.
    @Suppress("DEPRECATION")
    private fun providerAvailable(pkg:String):Boolean = runCatching {
        val pm=context.packageManager
        val app=pm.getApplicationInfo(pkg,0)
        if(!app.enabled || pm.isPackageSuspended(pkg))return false
        val services=pm.queryIntentServices(Intent(VpnService.SERVICE_INTERFACE).setPackage(pkg),
            PackageManager.GET_META_DATA or PackageManager.MATCH_DISABLED_COMPONENTS)
            .map { it.serviceInfo }
        services.none { it.metaData?.getBoolean(VpnService.SERVICE_META_DATA_SUPPORTS_ALWAYS_ON,true)==false } &&
            pm.queryIntentServices(Intent(VpnService.SERVICE_INTERFACE).setPackage(pkg),0).any {
                it.serviceInfo.packageName==pkg && it.serviceInfo.exported &&
                    it.serviceInfo.permission==android.Manifest.permission.BIND_VPN_SERVICE
            }
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun vpnMatches(pkg:String) =
        manager.getAlwaysOnVpnPackage(admin) == pkg && manager.isAlwaysOnVpnLockdownEnabled(admin) &&
            manager.getAlwaysOnVpnLockdownWhitelist(admin) == bypass

    fun apply(host:String,vpn:String):String {
        check(context.owner() && context.active())
        check(!prefs.contains(journal))
        val session=prefs.getLong("start",-1)
        requireSession(session)
        val p = context.policy()
        require(host == p.getString("dns") && vpn == p.optString("vpn"))
        require(host.length <= 253 && host.matches(Regex("""([a-zA-Z0-9-]+\.)+[a-zA-Z]{2,63}""")))
        if (vpn.isNotEmpty()) {
            require(vpn != context.packageName && vpn != context.launcherPackage())
            if(!providerAvailable(vpn))
                return "VPN unavailable. Install or enable the selected always-on VPN app before applying network settings."
        }
        if (manager.getGlobalPrivateDnsMode(admin) != DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC ||
            manager.getAlwaysOnVpnPackage(admin) != null ||
            restrictions.any { manager.getUserRestrictions(admin).getBoolean(it) }) {
            return "Preserving existing network settings. Start with automatic DNS and no managed VPN."
        }
        val target = JSONObject().put("dns",host).put("vpn",vpn)
        check(prefs.edit().putString(journal,target.toString()).commit())
        return try {
            check(manager.setGlobalPrivateDnsModeSpecifiedHost(admin,host) == DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR)
            requireSession(session)
            if (vpn.isNotEmpty()) {
                manager.setAlwaysOnVpnPackage(admin,vpn,true,bypass)
                check(vpnMatches(vpn))
            }
            synchronized(restrictionLock) {
                requireSession(session)
                for (rule in restrictions) manager.addUserRestriction(admin,rule)
                check(dnsMatches(host))
            }
            if(setupIntact()) "Network settings verified on Android. Test connectivity separately."
            else "Network settings changed during setup. Check the VPN app and restore network settings before retrying."
        } catch (failure: Exception) {
            if (runCatching { restore(session) }.getOrDefault(false)) "Network setup failed. Previous settings restored."
            else "Network setup incomplete. Use Restore network settings."
        }
    }

    private fun requireSession(session:Long) {
        check(context.owner() && context.active() && prefs.getLong("start",-1)==session)
        check(!prefs.contains("guardBaseline"))
    }

    fun release():String {
        check(context.owner() && context.active())
        val session=prefs.getLong("start",-1)
        return try {
            if(restore(session)) {
                context.recordAuditEvent("network_restored", "manual parent release", captureLocation = true)
                "Automatic DNS restored. Network restrictions released."
            }
            else "Network settings changed outside this setup. Nothing was released. Check Private DNS and always-on VPN with a parent."
        } catch (_:Exception) {
            "Restore incomplete. Keep the phone with a parent, unlock again and retry."
        }
    }

    internal fun releaseForEndedSubscription():String {
        if(!context.owner() || !prefs.contains(journal)) return "No managed network settings active."
        return try {
            if(restoreForEndedSubscription()) "Automatic DNS restored. Network restrictions released."
            else "Network settings changed outside this setup. Nothing was released."
        } catch (_:Exception) {
            "Restore incomplete."
        }
    }

    fun updateOrApply(host: String, vpn: String): String {
        check(context.owner() && context.active())
        runCatching { KioskGuards(context).restore() }
        if (host.isEmpty() && vpn.isEmpty()) {
            return if (prefs.contains(journal)) releaseForEndedSubscription() else "Automatic DNS active."
        }
        if (!prefs.contains(journal)) {
            return apply(host, vpn)
        }
        require(host.length <= 253 && host.matches(Regex("""([a-zA-Z0-9-]+\.)+[a-zA-Z]{2,63}""")))
        if (vpn.isNotEmpty()) {
            require(vpn != context.packageName && vpn != context.launcherPackage())
            if (!providerAvailable(vpn)) {
                return "VPN unavailable. Install or enable the selected always-on VPN app before applying network settings."
            }
        }
        return try {
            check(manager.setGlobalPrivateDnsModeSpecifiedHost(admin, host) == DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR)
            if (vpn.isNotEmpty()) {
                manager.setAlwaysOnVpnPackage(admin, vpn, true, bypass)
            } else if (manager.getAlwaysOnVpnPackage(admin) != null) {
                manager.setAlwaysOnVpnPackage(admin, null, false)
            }
            synchronized(restrictionLock) {
                for (rule in restrictions) manager.addUserRestriction(admin, rule)
            }
            val target = JSONObject().put("dns", host).put("vpn", vpn)
            check(prefs.edit().putString(journal, target.toString()).commit())
            "Network settings updated."
        } catch (_: Exception) {
            "Network update incomplete. Check Private DNS settings."
        }
    }

    internal fun syncManagedDnsWithPolicy() {
        if (!context.isUnifiedApp() || !context.owner() || !prefs.contains(journal)) return
        runCatching {
            val desired = context.policy()
            val host = desired.optString("dns")
            val vpn = desired.optString("vpn")
            if (host.isEmpty() && vpn.isEmpty()) {
                releaseForEndedSubscription()
                return
            }
            if (setupIntact()) return
            if (vpn.isEmpty() && manager.getAlwaysOnVpnPackage(admin) == null &&
                host.length <= 253 && host.matches(Regex("""([a-zA-Z0-9-]+\.)+[a-zA-Z]{2,63}"""))
            ) {
                if (manager.setGlobalPrivateDnsModeSpecifiedHost(admin, host) == DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR) {
                    synchronized(restrictionLock) {
                        for (rule in restrictions) manager.addUserRestriction(admin, rule)
                    }
                    val target = JSONObject().put("dns", host).put("vpn", "")
                    prefs.edit().putString(journal, target.toString()).commit()
                }
            }
        }
    }

    internal fun forceClearAllAdminNetworkState() {
        if (!context.owner()) return
        runCatching {
            if (manager.getGlobalPrivateDnsMode(admin) == DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME) {
                manager.setGlobalPrivateDnsModeOpportunistic(admin)
            }
        }
        runCatching {
            if (manager.getAlwaysOnVpnPackage(admin) != null) {
                manager.setAlwaysOnVpnPackage(admin, null, false)
            }
        }
        synchronized(restrictionLock) {
            for (rule in restrictions) {
                runCatching { manager.clearUserRestriction(admin, rule) }
            }
            prefs.edit().remove(journal).commit()
        }
    }

    private fun restoreForEndedSubscription():Boolean {
        val change = JSONObject(requireNotNull(prefs.getString(journal,null)))
        val mode=manager.getGlobalPrivateDnsMode(admin)
        val strict=mode==DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME
        val automatic=DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC
        if(strict) {
            if(manager.getGlobalPrivateDnsHost(admin)!=change.getString("dns"))return false
        } else if(mode!=automatic)return false
        val active = manager.getAlwaysOnVpnPackage(admin)
        if(active!=null && (active!=change.getString("vpn") || !vpnMatches(active)))return false
        if(strict) {
            check(manager.setGlobalPrivateDnsModeOpportunistic(admin)==DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR)
        }
        check(manager.getGlobalPrivateDnsMode(admin)==automatic)
        if(active!=null) {
            check(vpnMatches(active))
            manager.setAlwaysOnVpnPackage(admin,null,false)
        }
        synchronized(restrictionLock) {
            check(manager.getAlwaysOnVpnPackage(admin)==null && manager.getGlobalPrivateDnsMode(admin)==automatic)
            for (rule in restrictions) manager.clearUserRestriction(admin,rule)
            check(restrictions.none { manager.getUserRestrictions(admin).getBoolean(it) })
            check(prefs.edit().remove(journal).commit())
        }
        return true
    }

    private fun restore(session:Long):Boolean {
        val change = JSONObject(requireNotNull(prefs.getString(journal,null)))
        val mode=manager.getGlobalPrivateDnsMode(admin)
        val strict=mode==DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME
        val automatic=DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC
        // A mismatch must not lift lockdown or remove a restriction. Automatic
        // DNS and an absent VPN are also valid intermediate rollback states.
        if(strict) {
            if(manager.getGlobalPrivateDnsHost(admin)!=change.getString("dns"))return false
        } else if(mode!=automatic)return false
        val active = manager.getAlwaysOnVpnPackage(admin)
        if(active!=null && (active!=change.getString("vpn") || !vpnMatches(active)))return false
        requireSession(session)
        if(strict) {
            check(manager.setGlobalPrivateDnsModeOpportunistic(admin)==DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR)
        }
        check(manager.getGlobalPrivateDnsMode(admin)==automatic)
        if(active!=null) {
            requireSession(session)
            check(vpnMatches(active))
            manager.setAlwaysOnVpnPackage(admin,null,false)
        }
        synchronized(restrictionLock) {
            requireSession(session)
            check(manager.getAlwaysOnVpnPackage(admin)==null && manager.getGlobalPrivateDnsMode(admin)==automatic)
            for (rule in restrictions) manager.clearUserRestriction(admin,rule)
            check(restrictions.none { manager.getUserRestrictions(admin).getBoolean(it) })
            check(prefs.edit().remove(journal).commit())
        }
        return true
    }
}
