package org.kidsphone.agent

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import org.json.JSONObject

private const val MAX_BYTES=256L*1024*1024
private val digestPattern=Regex("[a-f0-9]{64}")
private fun ByteArray.hex()=joinToString(""){"%02x".format(it)}
private fun PackageInfo.publisher():String {
    val signer=requireNotNull(signingInfo).apkContentsSigners.single()
    return MessageDigest.getInstance("SHA-256").digest(signer.toByteArray()).hex()
}

internal data class ApprovedApk(val id:String,val pkg:String,val version:Long,val sha:String,val signer:String,
                               val revision:Long,val until:Long) {
    fun validate(policy:JSONObject,handoff:InstallState?=null) {
        require(id.matches(Regex("[a-f0-9]{32}")) && revision==policy.getLong("revision"))
        require(pkg.length<=255 && pkg.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")))
        require(!pkg.startsWith("org.kidsphone.") && !pkg.startsWith("io.homeassistant.companion.android"))
        require(pkg !in setOf("com.android.vending","com.android.settings","com.google.android.gm",
            "com.google.android.gm.lite",policy.optString("vpn")))
        when(policy.getJSONObject("apps").optString(pkg)) {
            "hide" -> Unit
            "install" -> require(handoff!=null && handoff.granted && handoff.pkg==pkg &&
                SystemClock.elapsedRealtime()<handoff.deadline)
            else -> throw IllegalArgumentException("Unsupported APK rule")
        }
        require(version in 1L..9007199254740991L && digestPattern.matches(sha) && digestPattern.matches(signer))
    }
}

private fun Context.validateApk(grant:ApprovedApk):InstallState? {
    val current=policy()
    val handoff=if(current.getJSONObject("apps").optString(grant.pkg)=="install")installState(current) else null
    if(handoff!=null) require(grant.pkg in installChoices())
    grant.validate(current,handoff)
    return handoff
}

private fun approval(j:JSONObject)=ApprovedApk(j.getString("id"),j.getString("package"),
    j.getLong("version"),j.getString("sha256"),j.getString("signer"),j.getLong("revision"),j.getLong("until"))

internal fun Context.updateApkApproval(data:JSONObject,started:Long) {
    val p=prefs()
    val edit=p.edit().remove("apkApproval")
    val raw=data.optJSONObject("apkApproval")
    val validated=raw?.let { runCatching {
        val candidate=approval(it)
        candidate to validateApk(candidate)
    }.getOrNull() }
    val grant=validated?.first
    val handoff=validated?.second
    val left=(grant?.until ?: 0)-data.optLong("serverTime",0)
    if(grant!=null && data.optLong("serverTime",0)>0 && boot()>=0 && left in 1L..900L &&
        grant.id!=p.getString("submittedApk",null)) {
        val same=grant.id==p.getString("apkId",null)
        val limit=minOf(started+left*1000L,handoff?.deadline ?: Long.MAX_VALUE)
        if(!same || (p.getInt("apkBoot",-1)==boot() && p.getString("apkHandoff",null)==handoff?.id)){
            edit.putString("apkApproval",raw.toString()).putString("apkId",grant.id)
                .putLong("apkEnd",if(same)minOf(limit,p.getLong("apkEnd",0)) else limit)
                .putString("apkHandoff",handoff?.id).putInt("apkBoot",boot())
        }
    }
    check(edit.commit())
}

internal fun Context.apkApproval():ApprovedApk? = runCatching {
    val p=prefs()
    check(active() && boot()>=0 && p.getInt("apkBoot",-1)==boot() &&
        SystemClock.elapsedRealtime()<p.getLong("apkEnd",0))
    approval(JSONObject(requireNotNull(p.getString("apkApproval",null)))).also {
        check(it.id!=p.getString("submittedApk",null))
        check(validateApk(it)?.id==p.getString("apkHandoff",null))
    }
}.getOrNull()

/** Parse only bytes already matched to the approved artifact. Android verifies the APK at commit. */
internal fun Context.checkArchive(file:File,grant:ApprovedApk) {
    validateApk(grant)
    val pm=packageManager
    check(checkSelfPermission(android.Manifest.permission.QUERY_ALL_PACKAGES)==PackageManager.PERMISSION_GRANTED)
    val flags=PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_ACTIVITIES
    val archive=requireNotNull(pm.getPackageArchiveInfo(file.absolutePath,flags))
    require(archive.packageName==grant.pkg && archive.longVersionCode==grant.version &&
        archive.publisher()==grant.signer && archive.splitNames.isNullOrEmpty())
    require(archive.activities?.any { it.enabled && it.exported }==true)
    val existing=try { pm.getPackageInfo(grant.pkg,flags) } catch(_:PackageManager.NameNotFoundException){ null }
    if(existing!=null) require(!protectedPackage(grant.pkg) && existing.publisher()==grant.signer &&
        existing.longVersionCode<grant.version)
}

// Resume and boot cleanup may run concurrently with a parent submission.
// Keep ownership under one short lock, never across provider reads or IPC.
private val stagingLock=Any()
private var activeStage:File?=null
private val stagedName=Regex("""approved-[0-9]+[.]apk""")

// The Agent can stop while streaming to Android, before it has an
// installSession for the callback. Only recover the exact recorded session.
private const val PREPARING="preparingApk"

private fun Context.recoverPreparingApk(expected:Int?=null, retries:Int=4) {
    val journal=installPrefs()
    val id=synchronized(stagingLock) {
        if(activeStage!=null)return
        journal.getInt(PREPARING,-1)
    }
    if(id<0 || (expected!=null && id!=expected))return
    val installer=packageManager.packageInstaller
    val info=installer.getSessionInfo(id)
    if(info!=null) {
        if(info.installerPackageName!=packageName || info.isMultiPackage ||
            info.parentSessionId>=0 || info.isStaged)return
        if(info.isCommitted) {
            // Android accepted the submission before the Agent stopped.
            // Keep its callback and any outstanding confirmation intact.
            synchronized(stagingLock) {
                if(journal.getInt(PREPARING,-1)==id)journal.edit().remove(PREPARING).commit()
            }
            return
        }
        if(expected==null)installer.abandonSession(id)
        // Android may remove an abandoned session asynchronously. Leave the
        // journal in place until removal is observable, without blocking boot.
        if(installer.getSessionInfo(id)!=null) {
            if(retries>0) {
                val app=applicationContext
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    KioskReceiver.worker.execute { runCatching { app.recoverPreparingApk(id,retries-1) } }
                },500L)
            }
            return
        }
    }
    synchronized(stagingLock) {
        if(journal.getInt(PREPARING,-1)==id) {
            val claimed=journal.getInt("installSession",-1)==id
            val start=journal.getLong("installParent",-1)
            val bootId=journal.getInt("installBoot",-1)
            val edit=journal.edit().remove(PREPARING)
            if(claimed)edit.remove("installSession")
            val message=if(claimed)
                "Installation interrupted. Check the installed version and request fresh approval before retrying."
            else "Preparation interrupted. Sync and review approval before retrying."
            // A handled failure already recorded its message and removed
            // the parent reference while waiting for Android to clean up.
            if(start<0) {
                check(edit.commit())
                return
            }
            check(edit.putString("installState",message).commit())
            // Reconcile can also run from the kiosk worker. Close only the
            // parent session that began this submission, outside the locks.
            val app=applicationContext
            KioskReceiver.worker.execute { runCatching { app.closeInterruptedUpdate(start,bootId) } }
        }
    }
}

internal fun Context.clearOrphanApks() {
    runCatching { recoverPreparingApk() }
    val dir=cacheDir
    synchronized(stagingLock) {
        dir.listFiles()?.forEach { file ->
            if(file!=activeStage && stagedName.matches(file.name) && file.isFile)file.delete()
        }
    }
}

internal fun Context.stageApproved(input:InputStream, grant:ApprovedApk, sessionStart:Long,
                                   submit:(File)->Unit) {
    clearOrphanApks()
    val dir=cacheDir
    val file=synchronized(stagingLock) {
        check(activeStage==null && !installPrefs().contains(PREPARING))
        File.createTempFile("approved-", ".apk",dir).also { activeStage=it }
    }
    try {
        val digest=MessageDigest.getInstance("SHA-256")
        val space=StagingSpace(this)
        file.outputStream().use { out->
            val buffer=ByteArray(65536)
            var size=0L
            while(true) {
                val n=input.read(buffer)
                if(n<0)break
                size+=n
                require(n>0 && size<=MAX_BYTES)
                digest.update(buffer,0,n)
                space.beforeWrite(n)
                out.write(buffer,0,n)
            }
        }
        require(digest.digest().hex()==grant.sha)
        checkArchive(file,grant)
        check(apkApproval()==grant && prefs().getLong("start",-1)==sessionStart)
        submit(file)
    } finally {
        synchronized(stagingLock) {
            activeStage=null
            file.delete()
        }
    }
}

internal fun Context.installPrefs()=applicationContext.getSharedPreferences("install",Context.MODE_PRIVATE)

private fun Context.validInstall(start:Long,end:Long,bootId:Int)=
    active() && bootId>=0 && boot()==bootId && SystemClock.elapsedRealtime()<end &&
        prefs().getLong("start",-1)==start &&
        (installPrefs().getString("installHandoff",null)?.let { id ->
            installState()?.let { it.granted && it.id==id }==true
        } ?: true)

internal fun Context.expireInstall(review:Boolean=false) {
    val p=installPrefs()
    val id=p.getInt("installSession",-1)
    if(id<0)return
    val start=p.getLong("installParent",-2)
    val end=p.getLong("installEnd",0)
    if(validInstall(start,end,p.getInt("installBoot",-1))) {
        if(review && !owner()) {
            val deadline=minOf(end,start+prefs().getInt("minutes",0)*60000L)
            KioskSupervisor(this).reviewInstallAt(deadline,single=true)
        }
        return
    }
    val installer=packageManager.packageInstaller
    runCatching { installer.abandonSession(id) }
    if(installer.getSessionInfo(id)==null && p.getInt("installSession",-1)==id) {
        p.edit().remove("installSession").putString("installState","Session ended. Check installation status.").commit()
        runCatching { KioskSupervisor(this).reviewInstallAt(null,single=true) }
    }
}

internal fun Context.installApproved(input:InputStream,grant:ApprovedApk,sessionStart:Long) {
    val installer=packageManager.packageInstaller
    expireInstall()
    val journal=installPrefs()
    check(!journal.contains("installSession") && !journal.contains("platformSession"))
    check(owner() || packageManager.canRequestPackageInstalls())
    check(grant==apkApproval() && prefs().getLong("start",-1)==sessionStart)
    stageApproved(input,grant,sessionStart) { file->
        requireInstallSpace(file.length())
        val params=PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(grant.pkg)
        params.setSize(file.length())
        if(!owner())params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        val id=installer.createSession(params)
        try {
            check(journal.edit().putInt(PREPARING,id).putLong("installParent",sessionStart)
                .putInt("installBoot",boot()).commit())
            installer.openSession(id).use { session->
                session.openWrite("base.apk",0,file.length()).use { output->
                    file.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                val callback=Intent(this,InstallResult::class.java).setData(Uri.parse("kidsphone:install/$id"))
                val result=PendingIntent.getBroadcast(this,id,callback,PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                synchronized(transportLock) {
                    // Offline policy remains usable. Installing requires a fresh server decision.
                    check(!journal.contains("installSession") && !journal.contains("platformSession") && apkApproval()==grant)
                    requireInstallSpace(0)
                    check(prefs().getLong("start",-1)==sessionStart && claimApk(grant))
                    check(grant==apkApproval() && prefs().getLong("start",-1)==sessionStart)
                    checkArchive(file,grant)
                    val end=prefs().getLong("apkEnd",0)
                    val bootId=prefs().getInt("apkBoot",-1)
                    check(prefs().edit().putString("submittedApk",grant.id).remove("apkApproval").commit())
                    check(journal.edit().putInt("installSession",id).putLong("installParent",sessionStart)
                        .putString("installHandoff",prefs().getString("apkHandoff",null))
                        .putLong("installEnd",end).putInt("installBoot",bootId)
                        .putString("installState","Waiting for Android").commit())
                    requireInstallSpace(0)
                    check(validInstall(sessionStart,end,bootId))
                    session.commit(result.intentSender)
                    // Keep the recovery marker through Android's commit call.
                    journal.edit().remove(PREPARING).apply()
                }
            }
        } catch(e:Exception) {
            runCatching { installer.abandonSession(id) }
            if(journal.getInt(PREPARING,-1)==id) {
                val edit=journal.edit().remove("installParent").remove("installBoot")
                if(journal.getInt("installSession",-1)==id)edit.remove("installSession")
                if(runCatching { installer.getSessionInfo(id)==null }.getOrDefault(false))edit.remove(PREPARING)
                edit.putString("installState",e.installFailure("Submission failed. Review the approval.")).commit()
            }
            throw e
        }
    }
}

class InstallResult:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        val p=context.installPrefs()
        val id=p.getInt("installSession",-1)
        if(id<0 || intent.dataString!="kidsphone:install/$id" ||
            intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID,-1)!=id)return
        if(p.getInt(PREPARING,-1)==id)p.edit().remove(PREPARING).apply()
        val status=intent.getIntExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_FAILURE)
        if(status==PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val opened=runCatching {
                check(context.validInstall(p.getLong("installParent",-2),p.getLong("installEnd",0),p.getInt("installBoot",-1)))
                @Suppress("DEPRECATION")
                val prompt=requireNotNull(intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
                check(prompt.getIntExtra(PackageInstaller.EXTRA_SESSION_ID,-1)==id)
                context.expireInstall(review=true)
                check(p.getInt("installSession",-1)==id)
                context.startActivity(prompt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if(opened)return
            runCatching { context.packageManager.packageInstaller.abandonSession(id) }
        }
        runCatching { KioskSupervisor(context).reviewInstallAt(null,single=true) }
        p.edit().remove("installSession").putString("installState",
            when(status) {
                PackageInstaller.STATUS_SUCCESS -> "Android confirmed installation"
                PackageInstaller.STATUS_FAILURE_STORAGE -> STORAGE_MESSAGE
                else -> "Installation did not complete. Review the approval."
            }).commit()
    }
}
