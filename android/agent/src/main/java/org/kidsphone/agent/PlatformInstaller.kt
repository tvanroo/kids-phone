package org.kidsphone.agent

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

private const val AGENT = "org.kidsphone.agent"
private const val LAUNCHER = "org.kidsphone.launcher"
private const val SESSION = "platformSession"
private const val STATE = "platformState"
private const val MAX_FILE = 256L * 1024 * 1024
private val submitting = AtomicBoolean(false)
private val journalLock = Any()

private fun ByteArray.hexDigest() = joinToString("") { "%02x".format(it) }

private fun InputStream.copyChecked(expected: String, output: OutputStream, space: StagingSpace? = null) {
    val digest = MessageDigest.getInstance("SHA-256")
    var total = 0L
    val buf = ByteArray(65536)
    while (true) {
        val count = read(buf)
        if (count < 0) break
        total += count
        require(count > 0 && total <= MAX_FILE)
        digest.update(buf, 0, count)
        space?.beforeWrite(count)
        output.write(buf, 0, count)
    }
    require(total > 0 && digest.digest().hexDigest() == expected)
}

private fun PackageInfo.signerHash(): String {
    val only = requireNotNull(signingInfo).apkContentsSigners.single()
    return MessageDigest.getInstance("SHA-256").digest(only.toByteArray()).hexDigest()
}

private data class Part(val pkg: String, val sha: String, val file: File) {
    fun verify(pm: PackageManager, grant: PlatformGrant) {
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val candidate = requireNotNull(pm.getPackageArchiveInfo(file.absolutePath, flags))
        val installed = pm.getPackageInfo(pkg, flags)
        val info = requireNotNull(candidate.applicationInfo)
        val debug = android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE
        require(info.minSdkVersion <= android.os.Build.VERSION.SDK_INT)
        require((info.flags and debug) == (requireNotNull(installed.applicationInfo).flags and debug))
        require(candidate.packageName == pkg && candidate.longVersionCode == grant.version)
        require(candidate.splitNames.isNullOrEmpty() && candidate.signerHash() == grant.signer)
        require(installed.longVersionCode < grant.version && installed.signerHash() == grant.signer)
    }
}

private fun Context.platformWindow(p: SharedPreferences): Boolean {
    val bootId = boot()
    return bootId >= 0 && p.getInt("platformBootId", -1) == bootId &&
        active() && p.getLong("platformParent", -2) == prefs().getLong("start", -1) &&
        policy().optLong("revision", -1) == p.getLong("platformRevision", -2) &&
        SystemClock.elapsedRealtime() < p.getLong("platformDeadline", 0)
}

private fun Context.platformInstalled(p: SharedPreferences): Boolean = runCatching {
    val version = p.getLong("platformVersion", -1)
    val signer = p.getString("platformSigner", null)
    listOf(AGENT, LAUNCHER).all { pkg ->
        val installed = packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
        installed.longVersionCode == version && installed.signerHash() == signer &&
            installed.splitNames.isNullOrEmpty()
    }
}.getOrDefault(false)

private fun Context.armConsentReview(p:SharedPreferences) {
    val parentEnd=p.getLong("platformParent",-1)+prefs().getInt("minutes",0)*60000L
    KioskSupervisor(this).reviewInstallAt(minOf(parentEnd,p.getLong("platformDeadline",0)))
}

private fun SharedPreferences.finishPlatform(context:Context, id: Int, message: String) {
    if (getInt(SESSION, -1) != id) return
    runCatching { KioskSupervisor(context).reviewInstallAt(null) }
    check(edit().remove(SESSION).remove("platformVersion").remove("platformSigner")
        .remove("platformParent").remove("platformBootId").remove("platformDeadline")
        .remove("platformRevision").remove("platformChild").putString(STATE, message).commit())
}

private fun PackageInstaller.abandonPair(p: SharedPreferences, id: Int) {
    runCatching { abandonSession(id) }
    // Abandoning an attached child is handled by its parent. Cover an interrupted attachment.
    val child = p.getInt("platformChild", -1)
    if (child >= 0) runCatching { abandonSession(child) }
}

private fun Context.clearStaging() {
    File(cacheDir, "platform-pair").listFiles()?.forEach {
        if (it.name == "agent.apk" || it.name == "launcher.apk") it.delete()
    }
}

/** Called after process replacement, on resume and when a parent session ends. */
internal fun Context.reconcilePlatform() = synchronized(journalLock) {
    if (submitting.get()) return@synchronized
    clearStaging()
    clearOrphanApks()
    val p = installPrefs()
    val id = p.getInt(SESSION, -1)
    if (id < 0) return@synchronized
    if (platformInstalled(p)) {
        p.finishPlatform(this,id, "Both platform versions and signing certificates verified.")
        return@synchronized
    }
    val installer = packageManager.packageInstaller
    val info = installer.getSessionInfo(id)
    if (info != null && info.installerPackageName == AGENT && info.isMultiPackage &&
        info.isCommitted && platformWindow(p)) {
        if(!owner()) armConsentReview(p)
        return@synchronized
    }
    if (info == null || (info.installerPackageName == AGENT && info.isMultiPackage)) {
        if(info!=null && !info.isCommitted) {
            // No submitter in this process owns the unfinished pair. Close only the
            // initiating session, outside the journal lock and after cleanup.
            val start=p.getLong("platformParent",-1)
            val bootId=p.getInt("platformBootId",-1)
            val app=applicationContext
            KioskReceiver.worker.execute { runCatching { app.closeInterruptedUpdate(start,bootId) } }
        }
        installer.abandonPair(p,id)
        if (installer.getSessionInfo(id) != null) {
            p.edit().putString(STATE,"Waiting for Android to finish or cancel the update.").apply()
            return@synchronized
        }
    }
    p.finishPlatform(this,id, "Update not verified. Check both installed versions before retrying.")
}

internal fun Context.supportsPlatformInstall() = owner() || android.os.Build.VERSION.SDK_INT >= 33

internal fun Context.installPlatform(
    agent: InputStream, launcher: InputStream, grant: PlatformGrant, sessionStart: Long
) {
    synchronized(journalLock) {
        reconcilePlatform()
        check(submitting.compareAndSet(false,true))
    }
    val journal = installPrefs()
    val installer = packageManager.packageInstaller
    var id = -1
    var committed = false
    var failureMessage = "Submission failed. Check approval and both packages."
    try {
        check(packageName == AGENT && supportsPlatformInstall() && (owner() || packageManager.canRequestPackageInstalls()))
        check(!journal.contains(SESSION) && !journal.contains("installSession"))
        fun fresh() {
            check(platformApproval() == grant && prefs().getLong("start",-1) == sessionStart)
        }
        fresh()
        val dir = File(cacheDir,"platform-pair")
        check(dir.isDirectory || dir.mkdir())
        val parts = listOf(Part(AGENT, grant.agentSha256, File(dir,"agent.apk")),
            Part(LAUNCHER, grant.launcherSha256, File(dir,"launcher.apk")))
        for ((part, input) in parts.zip(listOf(agent, launcher))) {
            part.file.outputStream().use { input.copyChecked(part.sha,it,StagingSpace(this)) }
            part.verify(packageManager,grant)
            fresh()
        }
        // Android needs another copy of both verified APKs before commit.
        requireInstallSpace(parts.sumOf { it.file.length() })
        fun params() = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            if (!owner()) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        synchronized(transportLock) {
            fresh()
            check(!journal.contains(SESSION) && !journal.contains("installSession"))
            id = installer.createSession(params().apply { setMultiPackage() })
            check(journal.edit().putInt(SESSION,id).putLong("platformParent",sessionStart)
                .putLong("platformRevision",grant.revision).putLong("platformVersion",grant.version)
                .putString("platformSigner",grant.signer).putInt("platformBootId",boot())
                .putLong("platformDeadline",prefs().getLong("platformEnd",0))
                .putString(STATE,"Preparing both platform packages.").commit())
        }
        installer.openSession(id).use { parent ->
            for (part in parts) {
                fresh()
                val childId = installer.createSession(params().apply {
                    setAppPackageName(part.pkg)
                    setSize(part.file.length())
                })
                try {
                    check(journal.edit().putInt("platformChild",childId).commit())
                    parent.addChildSessionId(childId)
                } catch (error: Exception) {
                    runCatching { installer.abandonSession(childId) }
                    throw error
                }
                installer.openSession(childId).use { child ->
                    child.openWrite("base.apk",0,part.file.length()).use { out ->
                        part.file.inputStream().use { it.copyChecked(part.sha,out) }
                        child.fsync(out)
                    }
                }
            }
            check(parent.childSessionIds.size == 2)
            val callback = Intent(this,PlatformResult::class.java)
                .setData(Uri.parse("kidsphone:platform/$id"))
            val pending = PendingIntent.getBroadcast(this,id,callback,
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            synchronized(transportLock) {
                fresh()
                check(!journal.contains("installSession") && platformWindow(journal))
                parts.forEach { it.verify(packageManager,grant) }
                requireInstallSpace(0)
                check(consumePlatformApproval(grant,sessionStart))
                check(journal.edit().putString(STATE,"Waiting for Android.").commit())
                // Available space can change while the server consumes the approval.
                requireInstallSpace(0)
                check(platformWindow(journal) && !journal.contains("installSession"))
                parent.commit(pending.intentSender)
                committed = true
            }
        }
    } catch (error: Exception) {
        failureMessage = error.installFailure(failureMessage)
        throw error
    } finally {
        try {
            if (!committed && id >= 0) synchronized(journalLock) {
                installer.abandonPair(journal,id)
                journal.finishPlatform(this,id,failureMessage)
            }
        } finally {
            try { clearStaging() } finally { submitting.set(false) }
        }
    }
}

internal class PlatformResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent): Unit = synchronized(journalLock) {
        val p = context.installPrefs()
        val id = p.getInt(SESSION,-1)
        if (id < 0 || intent.dataString != "kidsphone:platform/$id") return@synchronized
        val callbackId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID,-1)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        // Android requests consent per child through the parent's status receiver.
        // Only the parent session can signal completion of the pair.
        if (callbackId != id) {
            if (status != PackageInstaller.STATUS_PENDING_USER_ACTION || callbackId < 0) return@synchronized
            val installer = context.packageManager.packageInstaller
            val parent = installer.getSessionInfo(id) ?: return@synchronized
            val child = installer.getSessionInfo(callbackId) ?: return@synchronized
            if (!parent.isMultiPackage || !parent.isCommitted || parent.installerPackageName != AGENT ||
                callbackId !in parent.childSessionIds || child.parentSessionId != id ||
                child.installerPackageName != AGENT) return@synchronized
        }
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val shown = runCatching {
                    check(context.platformWindow(p))
                    @Suppress("DEPRECATION")
                    val prompt = requireNotNull(intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
                    check(prompt.getIntExtra(PackageInstaller.EXTRA_SESSION_ID,-1)==callbackId)
                    context.armConsentReview(p)
                    context.startActivity(prompt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isSuccess
                if (!shown) {
                    context.packageManager.packageInstaller.abandonPair(p,id)
                    p.finishPlatform(context,id,"Confirmation unavailable. Review the update in parent mode.")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                if (context.platformInstalled(p))
                    p.finishPlatform(context,id,"Both platform versions and signing certificates verified.")
                else p.edit().putString(STATE,"Android completed the update. Verify both versions.").apply()
            }
            PackageInstaller.STATUS_FAILURE_STORAGE -> p.finishPlatform(context,id,STORAGE_MESSAGE)
            else -> p.finishPlatform(context,id,"Android did not complete the platform update.")
        }
        Unit
    }
}
