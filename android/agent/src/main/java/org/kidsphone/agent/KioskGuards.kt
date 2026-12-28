package org.kidsphone.agent

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.UserManager
import org.json.JSONObject
import org.kidsphone.isUnifiedApp

// Serialize the shared DNS/VPN restriction flags with network setup and recovery.
// Never hold this lock during a provider connection check.
internal val restrictionLock=Any()

/** Owned by the supervisor. Persist the previous admin state before the first mutation. */
internal class KioskGuards(private val c:Context) {
    private val admin=ComponentName(c,Admin::class.java)
    private val dpm=c.getSystemService(DevicePolicyManager::class.java)
    private val prefs=c.prefs()
    private val features=DevicePolicyManager.LOCK_TASK_FEATURE_BLOCK_ACTIVITY_START_IN_TASK or
        DevicePolicyManager.LOCK_TASK_FEATURE_KEYGUARD or
        DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS or
        DevicePolicyManager.LOCK_TASK_FEATURE_HOME or
        DevicePolicyManager.LOCK_TASK_FEATURE_SYSTEM_INFO
    private val secure=DevicePolicyManager.KEYGUARD_DISABLE_SECURE_NOTIFICATIONS or
        DevicePolicyManager.KEYGUARD_DISABLE_UNREDACTED_NOTIFICATIONS or
        DevicePolicyManager.KEYGUARD_DISABLE_WIDGETS_ALL or
        DevicePolicyManager.KEYGUARD_DISABLE_TRUST_AGENTS
    private val restrictions=setOf(
        UserManager.DISALLOW_CREATE_WINDOWS, UserManager.DISALLOW_ADD_USER,
        UserManager.DISALLOW_USER_SWITCH, UserManager.DISALLOW_MODIFY_ACCOUNTS,
        UserManager.DISALLOW_INSTALL_APPS, UserManager.DISALLOW_UNINSTALL_APPS,
        UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY,
        UserManager.DISALLOW_CONFIG_DATE_TIME, UserManager.DISALLOW_CONFIG_VPN,
        UserManager.DISALLOW_CONFIG_PRIVATE_DNS, UserManager.DISALLOW_DEBUGGING_FEATURES,
        UserManager.DISALLOW_SAFE_BOOT, UserManager.DISALLOW_FACTORY_RESET,
        UserManager.DISALLOW_APPS_CONTROL, UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA,
        UserManager.DISALLOW_SYSTEM_ERROR_DIALOGS
    )

    private val networkOwnedRules=setOf(
        UserManager.DISALLOW_CONFIG_PRIVATE_DNS,
        UserManager.DISALLOW_CONFIG_VPN
    )

    private fun isDebugBuild()=(c.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE)!=0
    private fun quarantineMode()=c.policy().optString("playStoreMode")=="quarantine"
    private fun effectiveRestrictions():Set<String> {
        val rules=restrictions.toMutableSet()
        if(quarantineMode())rules.remove(UserManager.DISALLOW_INSTALL_APPS)
        if(isDebugBuild())rules.remove(UserManager.DISALLOW_DEBUGGING_FEATURES)
        return rules
    }

    private fun current()=dpm.getUserRestrictions(admin)
    fun activityGuard()=dpm.getLockTaskFeatures(admin)==features
    fun missing():Set<String> {
        val state=current()
        val pending=effectiveRestrictions().filterNot { state.getBoolean(it) }.toMutableSet()
        if((dpm.getKeyguardDisabledFeatures(admin) and secure)!=secure)pending.add("secure_notifications")
        return pending
    }
    fun systemGuard()=missing().isEmpty()

    fun enforce():Boolean = synchronized(restrictionLock) {
        val state=current()
        val keyguard=dpm.getKeyguardDisabledFeatures(admin)
        if(!prefs.contains("guardBaseline")){
            val saved=JSONObject().put("features",dpm.getLockTaskFeatures(admin)).put("keyguard",keyguard)
            val keepNet=prefs.contains("networkChange")
            for(rule in restrictions){
                val preExisting=if(c.isUnifiedApp()){
                    keepNet && rule in networkOwnedRules && state.getBoolean(rule)
                } else {
                    state.getBoolean(rule)
                }
                saved.put(rule,preExisting)
            }
            check(prefs.edit().putString("guardBaseline",saved.toString()).commit())
        }
        val activeRules=effectiveRestrictions()
        // Apply each independently. An unsupported OEM setting must not disable the rest.
        if(!activityGuard())runCatching { dpm.setLockTaskFeatures(admin,features) }
        if((keyguard and secure)!=secure)runCatching { dpm.setKeyguardDisabledFeatures(admin,keyguard or secure) }
        for(rule in activeRules)if(!state.getBoolean(rule))runCatching { dpm.addUserRestriction(admin,rule) }
        runCatching { dpm.setStatusBarDisabled(admin,true) }
        if(quarantineMode() && state.getBoolean(UserManager.DISALLOW_INSTALL_APPS)){
            val baseline=runCatching { JSONObject(prefs.getString("guardBaseline","{}")!!) }.getOrDefault(JSONObject())
            if(baseline.has(UserManager.DISALLOW_INSTALL_APPS) && !baseline.getBoolean(UserManager.DISALLOW_INSTALL_APPS)){
                runCatching { dpm.clearUserRestriction(admin,UserManager.DISALLOW_INSTALL_APPS) }
            }
        }
        if(isDebugBuild() && state.getBoolean(UserManager.DISALLOW_DEBUGGING_FEATURES)){
            runCatching { dpm.clearUserRestriction(admin,UserManager.DISALLOW_DEBUGGING_FEATURES) }
        }
        return activityGuard() && systemGuard()
    }

    fun restore():Boolean = synchronized(restrictionLock) {
        val rawBaseline=prefs.getString("guardBaseline",null)
        val keepNet=prefs.contains("networkChange")
        if(rawBaseline==null){
            val state=current()
            for(rule in restrictions){
                if(keepNet && rule in networkOwnedRules) continue
                if(state.getBoolean(rule)) runCatching { dpm.clearUserRestriction(admin,rule) }
            }
            runCatching { dpm.setStatusBarDisabled(admin,false) }
            if(c.isUnifiedApp()){
                runCatching { dpm.setKeyguardDisabledFeatures(admin,0) }
                runCatching { dpm.setLockTaskFeatures(admin,DevicePolicyManager.LOCK_TASK_FEATURE_NONE) }
            }
            return true
        }
        val previous=JSONObject(rawBaseline)
        val featuresBefore=previous.getInt("features")
        val keyguardBefore=previous.getInt("keyguard")
        val owned=if(c.isUnifiedApp()){
            restrictions.filter { !(keepNet && it in networkOwnedRules) }
        } else {
            restrictions.filter { previous.has(it) && !previous.getBoolean(it) }
        }
        val state=current()
        for(rule in owned)if(state.getBoolean(rule))runCatching { dpm.clearUserRestriction(admin,rule) }
        runCatching { dpm.setStatusBarDisabled(admin,false) }
        runCatching { dpm.setKeyguardDisabledFeatures(admin,keyguardBefore) }
        runCatching { dpm.setLockTaskFeatures(admin,featuresBefore) }
        val after=current()
        if(dpm.getLockTaskFeatures(admin)!=featuresBefore ||
            dpm.getKeyguardDisabledFeatures(admin)!=keyguardBefore || owned.any { after.getBoolean(it) })return false
        return prefs.edit().remove("guardBaseline").commit()
    }

    fun ensureParentModeUnrestricted(): Unit = synchronized(restrictionLock) {
        if(!c.owner() || !c.active()) return@synchronized
        restore()
        val keepNet=prefs.contains("networkChange")
        val state=current()
        for(rule in restrictions){
            if(keepNet && rule in networkOwnedRules) continue
            if(state.getBoolean(rule)) runCatching { dpm.clearUserRestriction(admin,rule) }
        }
        runCatching { dpm.setStatusBarDisabled(admin,false) }
        Unit
    }
}
