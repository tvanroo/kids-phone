package org.kidsphone.agent

import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import com.google.zxing.DecodeHintType
import android.os.Build
import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import org.json.JSONObject
import org.kidsphone.schedulePause
import org.kidsphone.permitsApp
import org.kidsphone.appMinutes
import org.kidsphone.availableApps
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Only run through the local TLS harness with a fresh disposable emulator. */
class PairingTest {
    /** English disposable AVD only. Never interact with a third-party window. */
    private fun consentPrompts(cancel:Boolean, c:android.content.Context, interrupt:Boolean) {
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        val until=android.os.SystemClock.elapsedRealtime()+40000
        val seen=mutableSetOf<String>()
        val journal=c.installPrefs()
        while(journal.contains("platformSession") && android.os.SystemClock.elapsedRealtime()<until) {
            Thread.sleep(250)
            val window=automation.rootInActiveWindow ?: continue
            val pkg=window.packageName?.toString() ?: continue
            if(pkg !in setOf("com.google.android.packageinstaller","com.android.packageinstaller")) continue
            check(c.packageManager.getApplicationInfo(pkg,0).flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM!=0)
            val nodes=window.findAccessibilityNodeInfosByText("Kids Phone")
            val label=nodes.map { it.text?.toString() }.singleOrNull { it=="Kids Phone Agent" || it=="Kids Phone" }
                ?: continue
            if(label in seen) continue
            val action=if(cancel) "Cancel" else "Update"
            val button=window.findAccessibilityNodeInfosByText(action).singleOrNull {
                it.packageName==pkg && it.isClickable && it.isEnabled &&
                    it.text?.toString()?.equals(action,true)==true
            } ?: continue
            check(c.active() && journal.contains("platformSession"))
            if(interrupt && seen.size==1) {
                // The first system prompt was accepted. Leave the other package unconfirmed.
                check(!cancel && !c.owner())
                val id=journal.getInt("platformSession",-1)
                val info=requireNotNull(c.packageManager.packageInstaller.getSessionInfo(id))
                check(info.isMultiPackage && info.isCommitted && info.childSessionIds.size==2)
                check(c.getSharedPreferences("update-test",0).edit()
                    .putInt("boot",c.boot()).putInt("parent",id)
                    .putInt("first",info.childSessionIds[0])
                    .putInt("second",info.childSessionIds[1]).commit())
                return
            }
            if(button.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)) {
                seen.add(label)
                if(cancel) break
            }
        }
        check(seen.isNotEmpty() && !interrupt)
        if(cancel) {
            while(journal.contains("platformSession") && android.os.SystemClock.elapsedRealtime()<until)
                Thread.sleep(200)
            check(!journal.contains("platformSession"))
            check(journal.getString("platformState",null)=="Android did not complete the platform update.")
            c.session(0)
        } else check(!journal.contains("platformSession"))
    }

    // Some Android installers leave a stale button after the session is abandoned.
    private fun checkExpiredPrompt(c:android.content.Context,single:Boolean=false) {
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        val installers=setOf("com.google.android.packageinstaller","com.android.packageinstaller")
        val window=automation.rootInActiveWindow ?: return
        val pkg=window.packageName?.toString() ?: return
        if(pkg !in installers)return
        check(c.packageManager.getApplicationInfo(pkg,0).flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM!=0)
        val labels=if(single)setOf("Disposable APK fixture") else setOf("Kids Phone","Kids Phone Agent")
        check(window.findAccessibilityNodeInfosByText(labels.first()).any { it.text?.toString() in labels })
        val action=if(single)"Install" else "Update"
        val update=window.findAccessibilityNodeInfosByText(action).single {
            it.packageName==pkg && it.isClickable && it.isEnabled && it.text?.toString()?.equals(action,true)==true
        }
        check(update.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
        c.getFileStreamPath(if(single)"expired-apk" else "expired-prompt").writeText("clicked")
        for(i in 1..30) {
            Thread.sleep(200)
            val active=automation.rootInActiveWindow?.packageName?.toString() ?: continue
            if(active !in installers)return
        }
        error("Expired installer prompt still visible")
    }

    // Interrupt promotion after a real HTTPS probe. Only STOP_AFTER_WRITE
    // commits the primary and ends the disposable instrumentation process.
    private enum class Fault { DROP, MEMORY_ONLY, STOP_AFTER_WRITE }
    private class InterruptedPromotion(base:android.content.Context, val fault:Fault):ContextWrapper(base) {
        private var visible:String?=null
        var interrupted=false
            private set

        override fun getSharedPreferences(name:String, mode:Int):SharedPreferences {
            val store=super.getSharedPreferences(name,mode)
            if(name!="private")return store
            return object:SharedPreferences by store {
                override fun getString(key:String?,defValue:String?):String? =
                    if(key=="proof" && visible!=null)visible else store.getString(key,defValue)
                override fun edit():SharedPreferences.Editor {
                    val editor=store.edit()
                    return object:SharedPreferences.Editor by editor {
                        private var promoting=false
                        override fun putString(key:String?,value:String?)=apply {
                            if(key=="proof") {
                                check(value!=null && value==store.getString("repairFallback",null))
                                promoting=true
                            }
                            editor.putString(key,value)
                        }
                        override fun remove(key:String?)=apply {
                            check(!promoting)
                            editor.remove(key)
                        }
                        override fun commit():Boolean {
                            if(!promoting)return editor.commit()
                            check(!interrupted)
                            interrupted=true
                            if(fault==Fault.STOP_AFTER_WRITE) {
                                check(editor.commit())
                                check(store.getString("proof",null)==store.getString("repairFallback",null))
                                val pid=android.os.Process.myPid()
                                check(baseContext.getSharedPreferences("promotion-test",0).edit()
                                    .putInt("stopped",pid).commit())
                                android.os.Process.killProcess(pid)
                                error("Expected instrumentation process to stop")
                            }
                            if(fault==Fault.MEMORY_ONLY)visible=requireNotNull(store.getString("repairFallback",null))
                            return false
                        }
                    }
                }
            }
        }
    }

    // Change only the space reading. Keep actual cache files, PackageInstaller
    // sessions, approvals and server communication in the disposable fixture.
    private fun storageFailures(c:android.content.Context, pair:Boolean, claimedId:String?=null,
                                submit:(android.content.Context)->Unit) {
        val installer=c.packageManager.packageInstaller
        val original=installer.mySessions.map { it.sessionId }.toSet()
        fun opened()=installer.mySessions.any { it.sessionId !in original }
        val dir=c.cacheDir
        val parts=java.io.File(dir,"platform-pair")
        fun staged()=if(pair)java.io.File(parts,"launcher.apk").length() else
            dir.listFiles().orEmpty().filter { it.name.startsWith("approved-") && it.name.endsWith(".apk") }
                .sumOf { it.length() }
        check(staged()==0L)
        val submitted=if(pair)"submittedPlatform" else "submittedApk"
        val phases=if(claimedId==null)listOf("cache","session") else listOf("claimed")
        for(phase in phases) {
            var refused=false
            val limited=object:ContextWrapper(c) {
                override fun getCacheDir():java.io.File=object:java.io.File(dir.path) {
                    override fun getUsableSpace():Long {
                        val underPressure=when(phase) {
                            "claimed" -> opened() && c.prefs().getString(submitted,null)==claimedId
                            "session" -> opened()
                            else -> staged()>0
                        }
                        if(underPressure) {
                            refused=true
                            return INSTALL_RESERVE-1
                        }
                        return dir.usableSpace
                    }
                }
            }
            val failure=runCatching { submit(limited) }.exceptionOrNull()
            check(refused && failure is InstallSpaceUnavailable && failure.installFailure("")==STORAGE_MESSAGE)
            check(!c.installPrefs().contains("installSession") && !c.installPrefs().contains("platformSession"))
            if(phase=="claimed") {
                check(c.prefs().getString(submitted,null)==claimedId)
                check(c.installPrefs().getString(if(pair)"platformState" else "installState",null)==STORAGE_MESSAGE)
                check(c.sync().startsWith("Received policy"))
                check(c.apkApproval()==null && c.platformApproval()==null)
            }
            if(pair && phase=="session")check(c.installPrefs().getString("platformState",null)==STORAGE_MESSAGE)
            check(staged()==0L && !java.io.File(parts,"agent.apk").exists() && !java.io.File(parts,"launcher.apk").exists())
            val deadline=android.os.SystemClock.elapsedRealtime()+5000
            while(opened() && android.os.SystemClock.elapsedRealtime()<deadline)Thread.sleep(100)
            check(!opened())
            if(!pair) {
                c.reconcilePlatform()
                check(!c.installPrefs().contains("preparingApk") && c.active())
                if(phase!="cache")check(c.installPrefs().getString("installState",null)==STORAGE_MESSAGE)
            }
        }
        val full=android.system.ErrnoException("write",android.system.OsConstants.ENOSPC)
        check(java.io.IOException(full).installFailure("other")==STORAGE_MESSAGE)
        check(java.io.IOException().installFailure("other")=="other")
    }

    @Test fun exchange() {
        val op = InstrumentationRegistry.getArguments().getString("pairStep")
        assumeTrue(op != null)
        check(Build.MODEL.contains("sdk") || Build.FINGERPRINT.contains("generic"))
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val file = target.getFileStreamPath("pair-test")
        val fixture = try { JSONObject(file.readText()) } finally { file.delete() }
        val run = fixture.getString("run")
        check(run.matches(Regex("[a-f0-9]{16}")))
        val relock=fixture.optBoolean("relock")
        val consent=fixture.optBoolean("consent")
        val periodReport=fixture.optBoolean("periodReport")
        val live=fixture.optBoolean("scheduleLive") || periodReport
        val reconnect=fixture.optBoolean("reconnect")
        val c = if(relock || consent || live || reconnect) {
            // System callbacks must use the same preferences as the test.
            check(target.owner()==(relock || live) && listOf(relock,consent,live,reconnect).count { it }==1)
            val real=target.prefs()
            if(op=="interrupted" || ((reconnect || periodReport) && op=="pair")) {
                check(real.all.isEmpty())
                check(real.edit().putString("fixtureRun",run).commit())
            }
            check(real.getString("fixtureRun",null)==run)
            target
        } else object : ContextWrapper(target) {
            override fun getSharedPreferences(name: String, mode: Int) =
                target.getSharedPreferences("fixture-$run-$name", mode)
        }
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(fixture.getString("ca").byteInputStream())
        val store = KeyStore.getInstance(KeyStore.getDefaultType())
        store.load(null)
        store.setCertificateEntry("local",cert)
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        trust.init(store)
        val tls = SSLContext.getInstance("TLS")
        tls.init(null, trust.trustManagers, null)
        val previous = HttpsURLConnection.getDefaultSSLSocketFactory()
        try {
            HttpsURLConnection.setDefaultSSLSocketFactory(tls.socketFactory)
            val prefs = c.prefs()
            check(!prefs.contains("hosts") || prefs.getBoolean("pairFixture",false))
            // Keep only a comparison digest in the fixture, separate from agent state.
            fun checkpoint(key:String, save:Boolean, vararg values:String) {
                val bytes=org.json.JSONArray(values.toList()).toString().toByteArray()
                val hash=Base64.encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(bytes),Base64.NO_WRAP)
                val snapshots=target.getSharedPreferences("fixture-$run-checkpoints",0)
                if(save)check(snapshots.edit().putString(key,hash).commit())
                else check(snapshots.getString(key,null)==hash)
            }
            fun decodeQr():String {
                val bytes = Base64.decode(fixture.getString("png"), Base64.DEFAULT)
                val bitmap = BitmapFactory.decodeByteArray(bytes,0,bytes.size)
                val w = bitmap.width
                val h = bitmap.height
                val pixels = IntArray(w*h)
                bitmap.getPixels(pixels,0,w,0,0,w,h)
                val source = RGBLuminanceSource(w,h,pixels)
                return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)),
                    mapOf(DecodeHintType.PURE_BARCODE to true)).text
            }
            fun pendingSnapshot(save:Boolean){
                val store=target.prefs()
                check(!store.contains("policy"))
                checkpoint("pending",save,
                    *listOf("hosts","id","proof","verifier","salt","sessionInstall").map {
                        requireNotNull(store.getString(it,null))
                    }.toTypedArray(),
                    store.getLong("start",-1).toString(),store.getInt("minutes",0).toString(),
                    store.getInt("boot",-1).toString())
            }
            when (op) {
                "autoPair", "resumeEnrollment" -> {
                    val inst=InstrumentationRegistry.getInstrumentation()
                    check(!target.owner())
                    check(android.os.ParcelFileDescriptor.AutoCloseInputStream(
                        inst.uiAutomation.executeShellCommand("getprop ro.boot.qemu.avd_name")
                    ).bufferedReader().use { it.readText().trim() }=="KidsPair")
                    val stop=fixture.optBoolean("stopEnrollment")
                    val expire=fixture.optBoolean("expireEnrollment")
                    val pin=if(stop || op=="resumeEnrollment")run+"A" else randomHex(12)+"A"
                    fun openSetup()=inst.startActivitySync(android.content.Intent(target,Main::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as Main
                    val until=android.os.SystemClock.elapsedRealtime()+45000L
                    fun await(condition:()->Boolean){
                        while(!condition()){
                            check(android.os.SystemClock.elapsedRealtime()<until)
                            Thread.sleep(200)
                        }
                    }
                    fun visible(text:String,node:android.view.accessibility.AccessibilityNodeInfo?=inst.uiAutomation.rootInActiveWindow):Boolean {
                        if(node==null)return false
                        return node.text?.contains(text)==true || (0 until node.childCount).any { visible(text,node.getChild(it)) }
                    }
                    if(op=="resumeEnrollment"){
                        pendingSnapshot(false)
                        val oldPid=target.getFileStreamPath("stopped-$run").readText().toInt()
                        check(oldPid!=android.os.Process.myPid())
                        check(target.active()!=expire)
                        val code=target.getFileStreamPath("fixture-confirm").readText()
                        check(target.deleteFile("fixture-confirm"))
                        val resumed=openSetup()
                        try {
                            if(expire){
                                await { visible("Unlock to pair") }
                                val start=target.prefs().getLong("start",-1)
                                val id=target.prefs().getString("id",null)
                                check(runCatching { target.syncSetup(start,id) }.exceptionOrNull() is IllegalStateException)
                                Thread.sleep(3500)
                                check(!target.active() && !visible("Sync now") && !visible("Get replacement code"))
                                pendingSnapshot(false)
                                inst.runOnMainSync {
                                    resumed.pin=pin
                                    resumed.submitPin()
                                }
                                await { target.active() && !resumed.busy }
                                check(resumed.pin.isEmpty())
                            }
                            await { visible("Confirm this phone") }
                            check(!visible("Pairing code") && !visible(code.chunked(4).joinToString(" ")))
                            if(!expire)pendingSnapshot(false)
                            await { target.prefs().contains("policy") && visible("Phone connected") }
                            await { target.getFileStreamPath("receipt-$run").exists() }
                            check(target.active() && target.policy().getLong("revision")>0)
                        } finally {
                            inst.runOnMainSync { resumed.finish() }
                            target.session(0)
                        }
                        return
                    }
                    check(target.prefs().all.isEmpty())
                    val raw=decodeQr()
                    val hosts=JSONObject(raw).getJSONArray("hosts")
                    check(hosts.length()==2 && hosts.getString(0)=="https://127.0.0.1:18463" &&
                        hosts.getString(1)=="https://127.0.0.1:18464")
                    target.preparePin(pin,pin,true).finish()
                    target.session(if(expire)1 else 2)
                    var screen=openSetup()
                    try {
                        val start=target.prefs().getLong("start",0)
                        fun rejected(value:String?,session:Long,reason:String){
                            inst.runOnMainSync { screen.scanned(value,session) }
                            await { visible(reason) }
                            check(listOf("hosts","id","proof").none { target.prefs().contains(it) })
                        }
                        rejected(raw,start-1,"Parent session ended")
                        rejected(null,start,"No code scanned")
                        rejected(JSONObject(raw).put("ticket",42).toString(),start,"Use the Kids Phone pairing QR")
                        inst.runOnMainSync { screen.scanned(raw,start) }
                        await { visible("Pairing code") || target.prefs().contains("policy") }
                        check(!target.prefs().contains("policy"))
                        val enrollment=requireNotNull(target.prefs().getString("id",null))
                        check(runCatching { target.syncSetup(start-1,enrollment) }.exceptionOrNull() is IllegalStateException)
                        check(runCatching { target.syncSetup(start,"other") }.exceptionOrNull() is IllegalStateException)
                        if(fixture.optBoolean("hostedEnrollment")){
                            fun displayedCode(node:android.view.accessibility.AccessibilityNodeInfo?):String? {
                                if(node==null)return null
                                val text=node.text?.toString().orEmpty()
                                if(text.matches(Regex("[0-9]{4} [0-9]{4}")))return text.replace(" ","")
                                return (0 until node.childCount).firstNotNullOfOrNull { displayedCode(node.getChild(it)) }
                            }
                            val code=requireNotNull(displayedCode(inst.uiAutomation.rootInActiveWindow))
                            val reopen=fixture.optBoolean("reopenEnrollment")
                            if(reopen){
                                inst.runOnMainSync { screen.finish() }
                                await { screen.isDestroyed }
                            }
                            target.openFileOutput("fixture-confirm",0).use { it.write(code.toByteArray()) }
                            if(stop){
                                pendingSnapshot(true)
                                val pid=android.os.Process.myPid()
                                target.getFileStreamPath("stopped-$run").writeText(pid.toString())
                                android.os.Process.killProcess(pid)
                                error("Agent still running")
                            }
                            if(reopen){
                                await { target.getFileStreamPath("approved-$run").exists() }
                                check(!target.prefs().contains("policy"))
                                screen=openSetup()
                                await { visible("Retrying automatically") }
                                check(!visible("Pairing code") && !visible(code.chunked(4).joinToString(" ")))
                                check(!target.prefs().contains("policy"))
                                target.openFileOutput("retry-$run",0).close()
                            }
                        }
                        await { target.prefs().contains("policy") && visible("Phone connected") }
                        check(!visible("Pairing code") && target.policy().getLong("revision")>0)
                        check(target.prefs().getString("id",null)==enrollment)
                        await { target.getFileStreamPath("receipt-$run").exists() }
                        check(target.active() && visible("Phone connected"))
                    } finally {
                        if(fixture.optBoolean("hostedEnrollment")){
                            target.deleteFile("fixture-confirm")
                        }
                        inst.runOnMainSync { screen.finish() }
                        target.session(0)
                    }
                }
                "repairStage", "repairLost", "repairRestage", "repairWait", "repairInterrupted", "repairStop", "repairRetry", "repairResumed", "fallbackResumed" -> {
                    check(c!==target && !target.prefs().contains("hosts"))
                    check(prefs.getBoolean("pairFixture",false) && !c.active())
                    val id=requireNotNull(prefs.getString("id",null))
                    val hosts=requireNotNull(prefs.getString("hosts",null))
                    val prior=c.policy()
                    val periods=c.smsPeriods().toString()
                    val proof=requireNotNull(prefs.getString("proof",null))
                    check(prior.getLong("revision")>0)
                    checkpoint("repair",op=="repairStage",id,hosts,prior.toString(),periods)
                    if(op=="repairLost") {
                        check(prefs.contains("repairProof") && prefs.contains("repairFallback"))
                        check(prefs.edit().remove("repairProof").remove("repairFallback").commit())
                        check(c.sync().startsWith("Sync unavailable."))
                        c.session(1)
                        try {
                            check(c.sync().startsWith("Phone credential unavailable."))
                            check(c.repairCredential(decodeQr()).startsWith("Repair unavailable."))
                            check(c.sync().startsWith("Repair pending."))
                            check(prefs.getString("proof",null)==proof)
                        } finally { c.session(0) }
                    } else if(op=="repairRestage") {
                        check(runCatching { DeviceProof.open(id,proof) }.isFailure)
                        val replacement=requireNotNull(prefs.getString("repairProof",null))
                        c.session(1)
                        val status=try { c.repairCredential(decodeQr()) } finally { c.session(0) }
                        check(status.startsWith("Confirm ") && prefs.getString("repairProof",null)==replacement)
                        check(c.sync().startsWith("Repair pending."))
                        val code=status.substringAfter("Confirm ").substringBefore(" ")
                        check(code.matches(Regex("[0-9a-f]{8}")))
                        target.openFileOutput("fixture-confirm",0).use { it.write(code.toByteArray()) }
                    } else if(op=="repairStage") {
                        val raw=decodeQr()
                        check(JSONObject(raw).getString("device")==id && !prefs.contains("repairProof"))
                        val healthy=DeviceProof.open(id,proof)
                        c.session(1)
                        try {
                            check(runCatching { c.repairCredential(raw) }.isFailure)
                            check(!prefs.contains("repairProof") && prefs.getString("proof",null)==proof)
                        } finally { c.session(0) }
                        // Bind a synthetic proof to different AAD in this run's private
                        // fixture only. Never invalidate or remove an Android Keystore key.
                        val broken=DeviceProof.seal("wrong-aad",randomHex(32))
                        check(runCatching { DeviceProof.open(id,broken) }.isFailure)
                        check(prefs.edit().putString("proof",broken).commit())
                        check(runCatching { c.repairCredential(raw) }.isFailure)
                        check(!prefs.contains("repairProof"))
                        c.session(1)
                        val status=try {
                            val extra=JSONObject(raw).put("hosts",org.json.JSONArray(hosts)).toString()
                            check(runCatching { c.repairCredential(extra) }.isFailure)
                            check(!prefs.contains("repairProof"))
                            val damaged=DeviceProof.sealForRepair("wrong-aad",randomHex(32))
                            check(prefs.edit().putString("repairProof",damaged).commit())
                            c.repairCredential(raw).also {
                                check(prefs.getString("repairFallback",null)==damaged)
                            }
                        } finally { c.session(0) }
                        check(status.startsWith("Confirm "))
                        val code=status.substringAfter("Confirm ").substringBefore(" ")
                        check(code.matches(Regex("[0-9a-f]{8}")))
                        val staged=requireNotNull(prefs.getString("repairProof",null))
                        check(staged.startsWith("v2:") && DeviceProof.open(id,staged)!=healthy)
                        check(DeviceProof.open(id,proof)==healthy && prefs.getString("proof",null)==broken)
                        target.openFileOutput("fixture-confirm",0).use { it.write(code.toByteArray()) }
                    } else {
                        val restarted=op=="repairRetry" || op=="fallbackResumed"
                        val fallback=restarted || op=="repairStop"
                        if(fallback)check(!prefs.contains("repairProof"))
                        val slot=if(fallback)"repairFallback" else "repairProof"
                        val staged=requireNotNull(prefs.getString(slot,null))
                        if(restarted) {
                            val stopped=c.getSharedPreferences("promotion-test",0).getInt("stopped",-1)
                            check(stopped>0 && stopped!=android.os.Process.myPid())
                            check(proof==staged)
                        } else check(runCatching { DeviceProof.open(id,proof) }.isFailure)
                        val candidate=DeviceProof.open(id,staged)
                        if(op=="repairStop") {
                            check(Build.MODEL.contains("sdk") || Build.FINGERPRINT.contains("generic"))
                            InterruptedPromotion(c,Fault.STOP_AFTER_WRITE).sync()
                            error("Expected a successful probe and interrupted promotion")
                        }
                        val status=if(op=="repairInterrupted") {
                            // Model a lost primary with the approved candidate still in reserve.
                            val damaged=requireNotNull(prefs.getString("repairFallback",null))
                            check(runCatching { DeviceProof.open(id,damaged) }.isFailure)
                            check(prefs.edit().putString("repairFallback",staged).putString("repairProof",damaged).commit())
                            // A consumed QR cannot start a second repair or displace the approved reserve.
                            c.session(1)
                            try {
                                check(c.repairCredential(decodeQr()).startsWith("Repair unavailable."))
                                check(prefs.getString("repairFallback",null)==staged)
                                check(prefs.getString("repairProof",null)==damaged)
                            } finally { c.session(0) }
                            check(prefs.edit().remove("repairProof").commit())
                            val memory=InterruptedPromotion(c,Fault.MEMORY_ONLY)
                            check(memory.sync().startsWith("Repair pending."))
                            check(memory.interrupted && memory.prefs().getString("proof",null)==staged)
                            check(memory.prefs().getString("repairFallback",null)==staged)
                            check(prefs.getString("proof",null)==proof)
                            // Both endpoints lose the next probe reply. A readable
                            // memory-only primary cannot bypass the pending repair.
                            check(memory.sync().startsWith("Repair pending."))
                            check(memory.policy().toString()==prior.toString() && !memory.active())
                            val fault=InterruptedPromotion(c,Fault.DROP)
                            fault.sync().also {
                                check(fault.interrupted && !prefs.contains("repairProof"))
                                check(prefs.getString("repairFallback",null)==staged)
                                check(prefs.getString("proof",null)==proof)
                            }
                        } else c.sync()
                        if(op=="repairInterrupted") {
                            check(status.startsWith("Repair pending."))
                        } else if(op=="repairRetry") {
                            check(status.startsWith("Repair pending."))
                            check(prefs.getString("proof",null)==staged && prefs.getString("repairFallback",null)==staged)
                        } else if(op=="repairWait") {
                            check(status.startsWith("Repair pending."))
                            check(prefs.getString("repairProof",null)==staged && prefs.getString("proof",null)==proof)
                        } else {
                            check(status.startsWith("Received policy") && !prefs.contains("repairProof"))
                            check(!prefs.contains("repairFallback"))
                            check(prefs.getString("proof",null)==staged && DeviceProof.open(id,staged)==candidate)
                            val current=c.policy()
                            check(current.getLong("revision")>=prior.getLong("revision"))
                            check(current.getInt("weekday")==prior.getInt("weekday"))
                            check(current.getInt("weekend")==prior.getInt("weekend"))
                            check(current.getJSONArray("numbers").toString()==prior.getJSONArray("numbers").toString())
                        }
                    }
                    if(op!="repairResumed" && op!="fallbackResumed")check(c.policy().toString()==prior.toString())
                    check(!c.active() && periods==c.smsPeriods().toString())
                    check(id==prefs.getString("id",null) && hosts==prefs.getString("hosts",null))
                }
                "pair", "replay", "interrupted" -> {
                    check(!prefs.contains("policy") && !prefs.contains("hosts"))
                    val raw=decodeQr()
                    val hosts = JSONObject(raw).getJSONArray("hosts")
                    check(hosts.length()==2 && hosts.getString(0)=="https://127.0.0.1:18463" &&
                        hosts.getString(1)=="https://127.0.0.1:18464")
                    if(fixture.optBoolean("upgrade")) {
                        check(reconnect && op=="pair")
                        val password=randomHex(12)+"A"
                        c.preparePin(password,password,true).finish()
                        check(prefs.getBoolean("recoveryPassword",false))
                    }
                    check(prefs.edit().putBoolean("pairFixture",true).commit())
                    c.session(1)
                    val status = try { c.sync(raw) } finally { c.session(0) }
                    when(op) {
                        "interrupted" -> {
                            check(status.startsWith("Pairing interrupted") && prefs.contains("proof"))
                            checkpoint("enrollment",true,requireNotNull(prefs.getString("proof",null)),
                                requireNotNull(prefs.getString("hosts",null)))
                        }
                        "replay" -> {
                            check(status.startsWith("Pairing rejected") && prefs.contains("proof"))
                            check(runCatching { c.restartPairing() }.isFailure)
                            c.session(1)
                            try { c.restartPairing() } finally { c.session(0) }
                            check(!prefs.contains("proof"))
                        }
                        else -> check(status.startsWith("Confirm "))
                    }
                    if(op=="pair")target.openFileOutput("fixture-confirm",0).use {
                        it.write(status.substringAfter("Confirm ").substringBefore(" ").toByteArray())
                    }
                    check(!prefs.contains("policy"))
                }
                "recover" -> {
                    checkpoint("enrollment",false,requireNotNull(prefs.getString("proof",null)),
                        requireNotNull(prefs.getString("hosts",null)))
                    check(!c.active() && !prefs.contains("policy"))
                    check(runCatching { c.renewConfirmation() }.isFailure)
                    check(c.sync().startsWith("Waiting for confirmation"))
                    c.session(1)
                    val status=try { c.renewConfirmation() } finally { c.session(0) }
                    check(status.startsWith("Confirm ") && !prefs.contains("policy"))
                    check(c.sync().startsWith("Waiting for confirmation"))
                    target.openFileOutput("fixture-confirm",0).use {
                        it.write(status.substringAfter("Confirm ").substringBefore(" ").toByteArray())
                    }
                }
                "restoreHeld" -> {
                    val saved=c.policy().toString()
                    val proof=prefs.getString("proof",null)
                    check(proof!=null && prefs.contains("policy") && !c.active())
                    check(c.sync().startsWith("Restore pending."))
                    check(runCatching { c.requestRestoreCode() }.isFailure)
                    c.session(1)
                    val status=try { c.requestRestoreCode() } finally { c.session(0) }
                    check(status.startsWith("Confirm "))
                    val code=status.substringAfter("Confirm ").substringBefore(" ")
                    check(code.matches(Regex("[0-9a-f]{8}")))
                    val held=c.sync()
                    check(held.startsWith("Restore pending.") && !held.contains(code))
                    check(!c.active() && saved==c.policy().toString() && proof==prefs.getString("proof",null))
                    target.openFileOutput("fixture-confirm",0).use { it.write(code.toByteArray()) }
                }
                "restoreResumed" -> {
                    val prior=c.policy()
                    val periods=c.smsPeriods()
                    val proof=prefs.getString("proof",null)
                    check(!c.active() && c.sync().startsWith("Received policy"))
                    val current=c.policy()
                    check(current.getLong("revision")>prior.getLong("revision"))
                    check(current.getInt("weekday")==fixture.getInt("weekday"))
                    check(current.getInt("weekend")==fixture.getInt("weekend"))
                    check(current.getJSONArray("numbers").toString()==prior.getJSONArray("numbers").toString())
                    val updated=c.smsPeriods()
                    check(periods.length()>0 && updated.length()==periods.length())
                    for(number in periods.keys())check(periods.getLong(number)!=updated.getLong(number))
                    check(proof==prefs.getString("proof",null) && !c.active())
                }
                "accountSetup" -> {
                    check(!c.active())
                    check(runCatching { c.accountExchange(0,null) }.isFailure)
                    c.session(1)
                    try {
                        val start=prefs.getLong("start",0)
                        val r=c.accountExchange(start,null).getJSONObject("accountSetup")
                        check(r.getString("kind")==fixture.getString("kind"))
                        check(r.getString("email")=="sample@example.org")
                        val id=r.getString("id")
                        val command=JSONObject().put("id",id).put("step","open")
                        check(c.accountExchange(start,command).getString("accountOpen")==id)
                        check(!c.accountExchange(start,command).has("accountOpen"))
                        check(setupIntent(r.getString("action")).resolveActivity(c.packageManager)!=null)
                        c.accountExchange(start,command.put("step","cancelled"))
                    } finally { c.session(0) }
                }
                "directoryCheck","directorySubmit","directoryLost","directoryRetry" -> {
                    // Preserve this instrumentation run's private preferences in the
                    // background contact waiter, just as the application does on device.
                    val app=object:ContextWrapper(c) {
                        override fun getApplicationContext():android.content.Context=this
                    }
                    val original="+1"+"2025550100"
                    val number="+1"+"2025550191"
                    val previous=c.smsPeriods().getLong(original)
                    fun entry():JSONObject? {
                        val rows=org.json.JSONArray(requireNotNull(app.visibleDirectory(app.policy())))
                        return (0 until rows.length()).map { rows.getJSONObject(it) }
                            .singleOrNull { it.getString("number")==number }
                    }
                    if(op=="directoryLost"){
                        val contact=JSONObject().put("name","Example").put("number",number)
                        check(prefs.edit().putString("outgoingContact",contact.toString()).commit())
                        check(!app.sync().startsWith("Received policy"))
                        check(JSONObject(prefs.getString("outgoingContact",null)!!).has("submission"))
                        check(entry()==null && !app.smsPeriods().has(number))
                    }else if(op=="directoryRetry"){
                        check(prefs.contains("outgoingContact"))
                        check(app.sync().startsWith("Received policy"))
                        check(!prefs.contains("outgoingContact") && entry()==null && !app.smsPeriods().has(number))
                    }else if(op=="directorySubmit"){
                        val country=prefs.getString("contactCountry",null)
                        check(country=="US" && entry()==null)
                        val normalized=org.kidsphone.ContactNumber.normalize("(202) 555-0191",country)
                        check(normalized==number)
                        val contact=JSONObject().put("name","Example").put("number",normalized).put("address","Sample Street")
                        check(prefs.edit().putString("outgoingContact",contact.toString()).commit())
                        check(app.sync().startsWith("Received policy"))
                        check(!prefs.contains("outgoingContact") && entry()?.optBoolean("pending")==true)
                        check(!app.smsPeriods().has(number))
                        val marker=app.cacheDir.resolve("pending-$run")
                        try {
                            check(marker.createNewFile())
                            val end=android.os.SystemClock.elapsedRealtime()+45000
                            // No manual sync after submission. The pending-contact
                            // waiter must observe the parent's decision over TLS.
                            while(entry()?.optBoolean("pending")!=false || !app.smsPeriods().has(number)){
                                check(android.os.SystemClock.elapsedRealtime()<end)
                                Thread.sleep(200)
                            }
                            // Let the listener finish its receipt before instrumentation exits.
                            synchronized(transportLock) {
                                check(entry()?.getString("address")=="Sample Street")
                            }
                        } finally { marker.delete() }
                    }else{
                        check(app.sync().startsWith("Received policy"))
                        check(prefs.getString("contactCountry",null)==fixture.getString("country"))
                        val approved=fixture.getBoolean("approved")
                        check((entry()!=null)==approved && app.smsPeriods().has(number)==approved)
                        if(approved)check(entry()?.getString("name")=="Example" && !entry()!!.optBoolean("pending"))
                    }
                    check(app.smsPeriods().getLong(original)==previous)
                }
                "sync" -> {
                    check(c.sync().startsWith("Received policy"))
                    check(c.policy().getInt("weekday")==fixture.getInt("expected"))
                    check(c.policy().getJSONArray("numbers").length()==1)
                    if(fixture.getInt("expected")!=60) {
                        val cap=if(fixture.getInt("expected")==20) 7 else 17
                        check(c.policy().getJSONObject("appMinutes").getInt("org.example.reader")==cap)
                        val monday=java.time.ZonedDateTime.parse("2026-12-21T16:00:00Z")
                        check(c.policy().schedulePause(monday)=="Scheduled break until 16:30")
                        check(c.policy().schedulePause(monday.plusMinutes(30))==null)
                        val boundary=JSONObject(requireNotNull(prefs.getString("boundary",null)))
                        check(boundary.getString("id")=="zone.test" && boundary.getInt("radius")==125)
                    } else check(!prefs.contains("boundary"))
                }
                "texting" -> {
                    val mode=fixture.getString("mode")
                    val before=c.smsPeriods()
                    check(!c.active() && c.sync().startsWith("Received policy"))
                    val policy=c.policy()
                    val periods=c.smsPeriods()
                    check(policy.optString("texting","approved")==mode)
                    check(c.contactState()==null && !c.active())
                    if(mode!="approved")check(policy.contactRule()==null)
                    if(mode=="off") {
                        check(periods.length()==0 && policy.getJSONArray("numbers").length()==0)
                    } else {
                        check(periods.length()==1 && policy.getJSONArray("numbers").length()==1)
                        val number=policy.getJSONArray("numbers").getString(0)
                        val epoch=periods.getLong(number)
                        check(epoch==policy.getJSONObject("approvalPeriods").getLong(number))
                        when(fixture.getString("history")) {
                            "same" -> check(before.getLong(number)==epoch)
                            "new" -> check(before.getLong(number)!=epoch)
                            "resume" -> check(before.length()==0)
                            else -> error("Unknown history expectation")
                        }
                    }
                }
                "music" -> {
                    check(c.sync().startsWith("Received policy"))
                    val current=c.policy()
                    val pkg="com.apple.android.music"
                    val expected=fixture.getString("mode")
                    check(!c.active() && !current.has("explicitFilter"))
                    check(current.getJSONObject("apps").getString(pkg)==expected)
                    check(current.permitsApp(pkg)==(expected=="allow"))
                    check(current.appMinutes()[pkg]==fixture.getInt("limit"))
                }
                "profileSwitch" -> {
                    val periods=c.smsPeriods().toString()
                    check(c.sync().startsWith("Received policy"))
                    val policy=c.policy()
                    check(policy.getInt("weekday")==20 && policy.getInt("weekend")==fixture.getInt("weekend"))
                    check(policy.getJSONObject("appMinutes").getInt("org.example.reader")==7)
                    check(periods==c.smsPeriods().toString() && !c.active())
                }
                "reward" -> {
                    check(c.sync().startsWith("Received policy"))
                    val minutes=fixture.getInt("minutes")
                    check(c.extraMinutes()==minutes && (c.activeReward()!=null)==(minutes>0))
                    check(!c.active())
                }
                "pause" -> {
                    check(c.sync().startsWith("Received policy"))
                    val p=c.policy()
                    check(!p.has("localPause"))
                    if(fixture.getBoolean("paused")) {
                        check(c.attachPause(p) in 1L..900000L && p.getString("localPause")=="*")
                    } else check(c.appPause()==null && c.attachPause(p)==Long.MAX_VALUE)
                }
                "hostedDns","restoreDns" -> {
                    check(c.owner() && !target.prefs().contains("hosts") && !target.prefs().getBoolean("managedKiosk",false))
                    val network=NetworkPolicy(c)
                    c.session(2)
                    try {
                        if(op=="hostedDns"){
                            val host="security.cloudflare-dns.com"
                            check(c.policy().getString("dns")==host && c.policy().getString("vpn").isEmpty())
                            check(network.apply(host,"").startsWith("Network settings verified"))
                            check(network.setupIntact())
                        }else{
                            check(network.release().startsWith("Automatic DNS restored"))
                            check(!c.prefs().contains("networkChange"))
                        }
                    } finally { c.session(0) }
                    check(c.sync().startsWith("Received policy"))
                }
                "guards" -> {
                    val admin=android.content.ComponentName(c,Admin::class.java)
                    val dpm=c.getSystemService(android.app.admin.DevicePolicyManager::class.java)
                    val am=c.getSystemService(android.app.ActivityManager::class.java)
                    check(c.owner() && !c.active() && !target.prefs().contains("hosts"))
                    check(!target.prefs().getBoolean("managedKiosk",false))
                    check(dpm.getLockTaskPackages(admin).isEmpty())
                    check(c.sync().startsWith("Received policy"))
                    val kiosk=KioskSupervisor(c)
                    try {
                        c.session(2)
                        kiosk.configure(true)
                        c.session(0)
                        val deadline=android.os.SystemClock.elapsedRealtime()+8000
                        while(am.lockTaskModeState!=android.app.ActivityManager.LOCK_TASK_MODE_LOCKED &&
                            android.os.SystemClock.elapsedRealtime()<deadline) Thread.sleep(100)
                        check(am.lockTaskModeState==android.app.ActivityManager.LOCK_TASK_MODE_LOCKED)
                        check(c.sync().startsWith("Received policy"))
                    } finally {
                        c.session(1)
                        try {
                            if(prefs.getBoolean("managedKiosk",false)) kiosk.configure(false)
                        } finally { c.session(0) }
                    }
                    check(dpm.getLockTaskPackages(admin).isEmpty())
                }
                "platformFull", "platformInterrupted", "platformInstall", "platformCancel", "platformStop", "platformPause", "platformExpiry" -> {
                    val interrupt=op=="platformPause" || op=="platformExpiry"
                    check((op!="platformCancel" && !interrupt) || consent)
                    check(c.owner()!=consent && !c.active())
                    c.session(if(op=="platformExpiry")1 else 3)
                    var submitted=false
                    try {
                        check(c.sync().startsWith("Received policy"))
                        val grant=requireNotNull(c.platformApproval())
                        val start=prefs.getLong("start",-1)
                        val agent=target.getFileStreamPath("platform-agent.apk")
                        val launcher=target.getFileStreamPath("platform-launcher.apk")
                        fun submit(broken:Boolean,context:android.content.Context=c) {
                            agent.inputStream().use { a ->
                                launcher.inputStream().use { l ->
                                    context.installPlatform(a,if(broken) byteArrayOf(0).inputStream() else l,grant,start)
                                }
                            }
                        }
                        check(runCatching { submit(true) }.isFailure)
                        check(!c.installPrefs().contains("platformSession") && c.platformApproval()==grant)
                        if(op=="platformFull") {
                            storageFailures(c,true,grant.id) { submit(false,it) }
                        } else if(op=="platformInterrupted") {
                            storageFailures(c,true) { submit(false,it) }
                            check(c.platformApproval()==grant)
                            check(runCatching { submit(false) }.isFailure)
                            check(!c.installPrefs().contains("platformSession"))
                            check(c.sync().startsWith("Received policy") && c.platformApproval()==null)
                        } else {
                            if(relock) {
                                KioskSupervisor(c).configure(true)
                                check(c.active() && prefs.getBoolean("managedKiosk",false))
                            }
                            if(consent) {
                                val i=InstrumentationRegistry.getInstrumentation()
                                val intent=android.content.Intent(target,Main::class.java)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                i.startActivitySync(intent)
                                i.waitForIdleSync()
                            }
                            if(op=="platformStop") {
                                check(relock && c.owner())
                                val journal=c.installPrefs()
                                // Stop at the final session check after both APK writes and the real claim.
                                submit(false,object:ContextWrapper(c) {
                                    override fun getSharedPreferences(name:String,mode:Int):SharedPreferences {
                                        val store=super.getSharedPreferences(name,mode)
                                        if(name=="private" && journal.getString("platformState",null)=="Waiting for Android.") {
                                            check(store.getString("submittedPlatform",null)==grant.id)
                                            val id=journal.getInt("platformSession",-1)
                                            val info=requireNotNull(packageManager.packageInstaller.getSessionInfo(id))
                                            check(info.isMultiPackage && !info.isCommitted && info.childSessionIds.size==2)
                                            check(c.getSharedPreferences("update-test",0).edit()
                                                .putInt("boot",c.boot()).putInt("parent",id)
                                                .putInt("first",info.childSessionIds[0])
                                                .putInt("second",info.childSessionIds[1]).commit())
                                            android.os.Process.killProcess(android.os.Process.myPid())
                                            error("Expected process exit before commit")
                                        }
                                        return store
                                    }
                                })
                                error("Expected interception")
                            }
                            submit(false)
                            submitted=true
                            if(consent) consentPrompts(op=="platformCancel",c,interrupt)
                            if(op=="platformExpiry") {
                                val journal=c.installPrefs()
                                val deadline=start+60000L
                                check(android.os.SystemClock.elapsedRealtime()<deadline-5000)
                                while(android.os.SystemClock.elapsedRealtime()<deadline-1000) {
                                    check(journal.contains("platformSession"))
                                    Thread.sleep(250)
                                }
                                while(journal.contains("platformSession") &&
                                    android.os.SystemClock.elapsedRealtime()<deadline+10000)Thread.sleep(200)
                                check(!c.active() && !journal.contains("platformSession"))
                                val marker=c.getSharedPreferences("update-test",0)
                                for(key in listOf("parent","first","second")) {
                                    val id=marker.getInt(key,-1)
                                    check(id>=0 && c.packageManager.packageInstaller.getSessionInfo(id)==null)
                                }
                                check(c.platformApproval()==null)
                                checkExpiredPrompt(c)
                            }
                        }
                    } finally { if(!submitted) c.session(0) }
                }
                "platformRestarted" -> {
                    val marker=c.getSharedPreferences("update-test",0)
                    val prior=marker.getInt("boot",-1)
                    check((relock || consent) && c.owner()==relock && !c.active() && prior>=0)
                    if(fixture.getBoolean("rebooted"))check(c.boot()>prior)
                    else check(relock && c.boot()==prior && prefs.getInt("minutes",-1)==0)
                    if(relock) {
                        val report=JSONObject()
                        KioskSupervisor(c).report(report)
                        for(key in listOf("managed","kiosk","activityGuard","systemGuard"))
                            check(report.getBoolean(key))
                    }
                    val journal=c.installPrefs()
                    check(!journal.contains("platformSession"))
                    check(journal.getString("platformState",null)=="Update not verified. Check both installed versions before retrying.")
                    for(key in listOf("parent","first","second")) {
                        val id=marker.getInt(key,-1)
                        check(id>=0 && c.packageManager.packageInstaller.getSessionInfo(id)==null)
                    }
                    for(file in listOf("agent.apk","launcher.apk"))
                        check(!java.io.File(c.cacheDir,"platform-pair/"+file).exists())
                    c.session(1)
                    try {
                        check(c.platformApproval()==null)
                        check(c.sync().startsWith("Received policy") && c.platformApproval()==null)
                    } finally { c.session(0) }
                }
                "platformVerified" -> {
                    if(relock) {
                        check(!c.active() && prefs.getInt("minutes",-1)==0)
                        val report=JSONObject()
                        KioskSupervisor(c).report(report)
                        for(key in listOf("managed","kiosk","activityGuard","systemGuard"))
                            check(report.getBoolean(key))
                    }
                    c.reconcilePlatform()
                    check(!c.installPrefs().contains("platformSession"))
                    check(c.installPrefs().getString("platformState",null)==
                        "Both platform versions and signing certificates verified.")
                    check(c.platformApproval()==null)
                    if(relock) {
                        c.session(1)
                        KioskSupervisor(c).configure(false)
                    }
                    c.session(0)
                    check(c.sync().startsWith("Received policy"))
                }
                "askInstall" -> {
                    val pkg="org.example.kidsfixture"
                    check(!c.active() && c.sync().startsWith("Received policy"))
                    check(c.installChoices()==setOf(pkg))
                    check(!c.policy().permitsApp(pkg))
                    check(runCatching { c.askForInstall("org.example.hidden") }.isFailure)
                    check(c.askForInstall(pkg)=="Installation request pending")
                    check(c.installState()?.granted==false)
                    check(c.parentAppIntent(pkg,ParentAction.PLAY_LISTING)==null)
                }
                "grantInstall" -> {
                    val pkg="org.example.kidsfixture"
                    check(c.askForInstall(pkg)=="Installation request approved")
                    val state=requireNotNull(c.installState())
                    check(state.granted && state.pkg==pkg && !c.active())
                    check(c.parentAppIntent(pkg,ParentAction.PLAY_LISTING)==null)
                    check(c.sync().startsWith("Received policy"))
                    check(requireNotNull(c.installState()).deadline<=state.deadline)
                    c.session(1)
                    try {
                        check(c.apkApproval()==null && c.installedApp(pkg)==null)
                    } finally { c.session(0) }
                }
                "apkExpiry" -> {
                    check(consent && !c.owner() && !c.active())
                    c.session(1)
                    val start=prefs.getLong("start",-1)
                    check(c.sync().startsWith("Received policy"))
                    val grant=requireNotNull(c.apkApproval())
                    check(grant.pkg=="org.example.kidsfixture" && c.installedApp(grant.pkg)==null)
                    val i=InstrumentationRegistry.getInstrumentation()
                    i.startActivitySync(android.content.Intent(target,Main::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    i.waitForIdleSync()
                    c.installApproved(Base64.decode(fixture.getString("apk"),Base64.DEFAULT).inputStream(),grant,start)
                    val journal=c.installPrefs()
                    val id=journal.getInt("installSession",-1)
                    check(id>=0)
                    val deadline=start+60000L
                    var shown=false
                    while(android.os.SystemClock.elapsedRealtime()<deadline-1000) {
                        check(journal.getInt("installSession",-1)==id)
                        if(!shown) {
                            val window=i.uiAutomation.rootInActiveWindow
                            shown=window!=null && window.packageName?.toString() in
                                setOf("com.google.android.packageinstaller","com.android.packageinstaller") &&
                                window.findAccessibilityNodeInfosByText("Disposable APK fixture").isNotEmpty()
                        }
                        Thread.sleep(250)
                    }
                    check(shown)
                    while(journal.contains("installSession") &&
                        android.os.SystemClock.elapsedRealtime()<deadline+10000)Thread.sleep(200)
                    check(!c.active() && !journal.contains("installSession"))
                    check(c.packageManager.packageInstaller.getSessionInfo(id)==null)
                    checkExpiredPrompt(c,single=true)
                    check(c.installedApp(grant.pkg)==null)
                }
                "installClaimRecovered" -> {
                    val marker=c.getSharedPreferences("staging-test",0)
                    val previous=marker.getInt("pid",-1)
                    val id=marker.getInt("session",-1)
                    check(previous>0 && previous!=android.os.Process.myPid() && id>=0)
                    val until=android.os.SystemClock.elapsedRealtime()+6000
                    val journal=c.installPrefs()
                    while(journal.contains("preparingApk") && android.os.SystemClock.elapsedRealtime()<until)
                        Thread.sleep(100)
                    check(!journal.contains("preparingApk") && !journal.contains("installSession"))
                    check(journal.getString("installState","")!!.startsWith("Installation interrupted"))
                    check(c.packageManager.packageInstaller.getSessionInfo(id)==null)
                    check(!java.io.File(c.cacheDir,requireNotNull(marker.getString("name",null))).exists())
                    if(relock) {
                        check(!c.active() && prefs.getInt("minutes",-1)==0)
                        val report=JSONObject()
                        KioskSupervisor(c).report(report)
                        for(key in listOf("managed","kiosk","activityGuard","systemGuard"))
                            check(report.getBoolean(key))
                    }
                    c.session(2)
                    try {
                        check(c.apkApproval()==null)
                        check(c.sync().startsWith("Received policy") && c.apkApproval()==null)
                    } finally { c.session(0) }
                }
                "installFull", "installStop", "installClaimStop", "install" -> {
                    check(c.owner() && !c.active())
                    val marker=c.getSharedPreferences("staging-test",0)
                    if(op=="install") {
                        val pid=marker.getInt("pid",-1)
                        check(pid>0 && pid!=android.os.Process.myPid())
                        val name=requireNotNull(marker.getString("name",null))
                        check(name.matches(Regex("""approved-[0-9]+[.]apk""")))
                        val orphan=java.io.File(c.cacheDir,name)
                        // Startup may already have removed the file verified before process death.
                        val deadline=android.os.SystemClock.elapsedRealtime()+5000
                        val id=marker.getInt("session",-1)
                        check(id>=0)
                        val installer=c.packageManager.packageInstaller
                        while((orphan.exists() || installer.getSessionInfo(id)!=null ||
                            c.installPrefs().contains("preparingApk")) && android.os.SystemClock.elapsedRealtime()<deadline)Thread.sleep(100)
                        check(installer.getSessionInfo(id)==null && !c.installPrefs().contains("preparingApk"))
                        check(!orphan.exists() && !c.installPrefs().contains("installSession"))
                    }
                    c.session(3)
                    try {
                        check(c.sync().startsWith("Received policy"))
                        val grant=requireNotNull(c.apkApproval())
                        check(grant.pkg=="org.example.kidsfixture" && grant.version==1L)
                        val apk=Base64.decode(fixture.getString("apk"),Base64.DEFAULT)
                        val start=prefs.getLong("start",-1)
                        if(op=="installFull") {
                            storageFailures(c,false,grant.id) { it.installApproved(apk.inputStream(),grant,start) }
                            check(c.installedApp(grant.pkg)==null)
                            return
                        }
                        if(op=="installStop" || op=="installClaimStop") {
                            val afterClaim=op=="installClaimStop"
                            if(relock && afterClaim)KioskSupervisor(c).configure(true)
                            // Stop at the free-space check on either side of the claim.
                            val dir=c.cacheDir
                            val stopping=object:ContextWrapper(c) {
                                override fun getCacheDir():java.io.File=object:java.io.File(dir.path) {
                                    override fun getUsableSpace():Long {
                                        val id=c.installPrefs().getInt("preparingApk",-1)
                                        if(id<0 || afterClaim!=(c.installPrefs().getInt("installSession",-1)==id))
                                            return dir.usableSpace
                                        if(afterClaim)check(prefs.getString("submittedApk",null)==grant.id)
                                        val installer=c.packageManager.packageInstaller
                                        val file=dir.listFiles().orEmpty().single { it.name.startsWith("approved-") }
                                        if(!afterClaim)c.session(0)
                                        c.reconcilePlatform()
                                        if(afterClaim)check(c.active())
                                        check(file.length()==apk.size.toLong())
                                        check(c.installPrefs().getInt("preparingApk",-1)==id)
                                        val info=requireNotNull(installer.getSessionInfo(id))
                                        check(!info.isCommitted && info.appPackageName==grant.pkg)
                                        val pid=android.os.Process.myPid()
                                        check(marker.edit().putInt("pid",pid).putString("name",file.name)
                                            .putInt("session",id).commit())
                                        android.os.Process.killProcess(pid)
                                        error("Expected interrupted APK preparation")
                                    }
                                }
                            }
                            stopping.installApproved(apk.inputStream(),grant,start)
                            error("Expected staged file")
                        }
                        fun rejected(bytes:ByteArray,test:ApprovedApk) {
                            var reached=false
                            check(runCatching { c.stageApproved(bytes.inputStream(),test,start){ reached=true } }.isFailure)
                            check(!reached)
                        }
                        rejected(apk+byteArrayOf(1),grant)
                        c.stageApproved(apk.inputStream(),grant,start) { file->
                            c.checkArchive(file,grant)
                            check(runCatching { c.checkArchive(file,grant.copy(signer="0".repeat(64))) }.isFailure)
                            check(runCatching { c.checkArchive(file,grant.copy(version=2)) }.isFailure)
                        }
                        check(runCatching { c.packageManager.getPackageInfo(grant.pkg,0) }.isFailure)
                        storageFailures(c,false) { it.installApproved(apk.inputStream(),grant,start) }
                        check(c.apkApproval()==grant && c.installedApp(grant.pkg)==null)
                        c.installApproved(apk.inputStream(),grant,start)
                        check(c.apkApproval()==null)
                        val deadline=android.os.SystemClock.elapsedRealtime()+30000
                        while(android.os.SystemClock.elapsedRealtime()<deadline &&
                            runCatching { c.packageManager.getPackageInfo(grant.pkg,0) }.isFailure)
                            Thread.sleep(300)
                        check(c.packageManager.getPackageInfo(grant.pkg,0).longVersionCode==1L)
                        while(android.os.SystemClock.elapsedRealtime()<deadline && c.installPrefs().contains("installSession"))
                            Thread.sleep(100)
                        check(c.installPrefs().getString("installState",null)=="Android confirmed installation")
                        check(c.sync().startsWith("Received policy") && c.apkApproval()==null)
                        val mode=c.policy().getJSONObject("apps").getString(grant.pkg)
                        if(mode=="hide")check(c.installState()==null)
                        else check(mode=="install" && c.installState()?.granted==true && c.installChoices().isEmpty())
                        if(mode=="install")check(c.parentAppIntent(grant.pkg,ParentAction.PLAY_LISTING)==null)
                        check(!c.policy().permitsApp(grant.pkg))
                        check(!c.getSystemService(android.app.admin.DevicePolicyManager::class.java)
                            .isLockTaskPermitted(grant.pkg))
                    } finally { c.session(0) }
                }
                "askContact" -> {
                    val number=fixture.getString("number")
                    check(c.sync().startsWith("Received policy"))
                    check(c.askForContact(number)=="Contact request pending")
                    check(c.contactState()?.granted==false && !c.smsPeriods().has(number))
                    check(!c.active())
                }
                "grantContact" -> {
                    val number=fixture.getString("number")
                    check(c.askForContact(number)=="Contact approved")
                    check(c.contactState()?.granted==true && !c.active())
                    val period=c.smsPeriods().getLong(number)
                    check(!c.policy().getJSONObject("approvalPeriods").has(number))
                    check(c.sync().startsWith("Received policy"))
                    check(c.smsPeriods().getLong(number)==period)
                }
                "noContact" -> {
                    check(c.sync().startsWith("Received policy"))
                    check(c.contactState()==null && !c.smsPeriods().has(fixture.getString("number")))
                }
                "askSchedule" -> {
                    val revoked=fixture.getString("revoked")
                    check(c.smsPeriods().has(revoked))
                    check(c.sync().startsWith("Received policy"))
                    check(c.contactState()==null && !c.smsPeriods().has(revoked))
                    check(c.smsPeriods().length()==1)
                    check(c.scheduleTarget()?.scope in setOf("break:0","late"))
                    if(live) {
                        c.session(2)
                        KioskSupervisor(c).configure(true)
                        c.session(0)
                        val until=android.os.SystemClock.elapsedRealtime()+10000
                        val am=c.getSystemService(android.app.ActivityManager::class.java)
                        while(am.lockTaskModeState!=android.app.ActivityManager.LOCK_TASK_MODE_LOCKED &&
                            android.os.SystemClock.elapsedRealtime()<until) Thread.sleep(100)
                        check(c.getSystemService(android.app.ActivityManager::class.java).lockTaskModeState==
                            android.app.ActivityManager.LOCK_TASK_MODE_LOCKED)
                        check(!c.getSystemService(android.app.admin.DevicePolicyManager::class.java)
                            .isLockTaskPermitted("org.example.kidsfixture"))
                    }
                    check(c.askForSchedule()=="Waiting for a parent")
                    check(c.scheduleState()?.granted==false && !c.active())
                }
                "grantSchedule" -> {
                    check(c.askForSchedule()=="Schedule exception approved")
                    val state=requireNotNull(c.scheduleState())
                    check(state.granted && !c.active())
                    val current=c.policy()
                    check(!current.has("localException"))
                    check(c.attachSchedule(current) in 1..60000)
                    check(current.schedulePause(java.time.ZonedDateTime.now())==null)
                    check(c.sync().startsWith("Received policy"))
                    check(requireNotNull(c.scheduleState()).deadline<=state.deadline)
                    if(!live) {
                        val raw=JSONObject(prefs.getString("scheduleState",null)!!)
                        check(prefs.edit().putString("scheduleState",raw.put("boot",-1).toString()).commit())
                        check(c.scheduleState()==null)
                        check(c.sync().startsWith("Received policy") && c.scheduleState()==null)
                        check(!prefs.contains("scheduleState"))
                    }
                }
                "askApp" -> {
                    check(live && !c.active() && c.sync().startsWith("Received policy"))
                    val app="org.example.kidsfixture"
                    check(app !in c.requestableApps())
                    check(!c.policy().permitsApp(app))
                    c.session(2)
                    KioskSupervisor(c).configure(true)
                    c.session(0)
                    check(c.requestableApps()==setOf(app))
                    check(runCatching { c.askForApp("com.android.settings") }.isFailure)
                    check(c.askForApp(app)=="App request pending")
                    check(c.appState()?.granted==false)
                    check(!c.getSystemService(android.app.admin.DevicePolicyManager::class.java)
                        .isLockTaskPermitted(app))
                }
                "grantApp" -> {
                    val app="org.example.kidsfixture"
                    check(live && c.askForApp(app)=="App approved")
                    val deadline=requireNotNull(c.appState()).deadline
                    check(c.sync().startsWith("Received policy"))
                    check(requireNotNull(c.appState()).deadline<=deadline)
                    val p=c.policy()
                    check(!p.has("localApp") && !p.permitsApp(app))
                    check(c.attachApp(p) in 1..60000 && p.permitsApp(app))
                    check(app !in p.availableApps(java.time.ZonedDateTime.now(),school=true))
                    check(!c.active())
                }
                "offlineSchedule","offlineApp" -> {
                    check(live && !c.active() && c.sync().startsWith("Unavailable"))
                    val app="org.example.kidsfixture"
                    val dpm=c.getSystemService(android.app.admin.DevicePolicyManager::class.java)
                    check(dpm.isLockTaskPermitted(app))
                    val deadline=if(op=="offlineApp") requireNotNull(c.appState()).deadline
                        else requireNotNull(c.scheduleState()).deadline
                    val am=c.getSystemService(android.app.ActivityManager::class.java)
                    val locked=android.app.ActivityManager.LOCK_TASK_MODE_LOCKED
                    check(am.lockTaskModeState==locked)
                    val activity=android.content.Intent().setClassName(app,"android.app.Activity")
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    c.startActivity(activity,android.app.ActivityOptions.makeBasic().setLockTaskEnabled(true).toBundle())
                    while(dpm.isLockTaskPermitted(app) && android.os.SystemClock.elapsedRealtime()<deadline+10000)
                        Thread.sleep(200)
                    check(c.scheduleState()==null && c.appState()==null && !dpm.isLockTaskPermitted(app))
                    check(dpm.isLockTaskPermitted(c.getSystemService(android.telecom.TelecomManager::class.java).defaultDialerPackage!!))
                    check(am.lockTaskModeState==locked && !c.active())
                }
                "withdrawAsk" -> {
                    check(live && !c.active() && c.sync().startsWith("Received policy"))
                    // Even a permanent remote allow may not promote an ask-only preparation.
                    check(!c.getSystemService(android.app.admin.DevicePolicyManager::class.java)
                        .isLockTaskPermitted("org.example.kidsfixture"))
                    check(c.requestableApps().isEmpty())
                }
                "releaseSchedule" -> {
                    check(live && !c.active() && c.scheduleState()==null)
                    c.session(1)
                    KioskSupervisor(c).configure(false)
                    c.session(0)
                }
                "askTime" -> {
                    check(c.askForTime()=="Waiting for a parent")
                    check(!c.active() && c.extraMinutes()==0)
                }
                "grantTime" -> {
                    check(c.askForTime()=="Extra time approved")
                    check(!c.active() && c.extraMinutes()==5)
                    val deadline=prefs.getLong("bonusDeadline",0)
                    check(c.sync().startsWith("Received policy"))
                    check(c.extraMinutes()==5 && prefs.getLong("bonusDeadline",0)<=deadline)
                    check(prefs.edit().putLong("bonusDeadline",0).commit())
                    check(c.extraMinutes()==0)
                    c.sync()
                    check(c.extraMinutes()==0 && !c.active())
                }
                "request" -> {
                    val abandoned=c.beginRequest()
                    check(prefs.edit().putInt("requestBoot",-1).commit())
                    check(c.sync(request=abandoned)=="Approval request expired")
                    val id=c.beginRequest()
                    check(id!=abandoned && c.beginRequest()==id)
                    val result=c.sync(request=id)
                    check((result=="Waiting for parent approval" ||
                        (fixture.optBoolean("upgrade") && result=="pending")) && !c.active())
                }
                "upgradeStart", "upgradeCheck", "upgradeEnd" -> {
                    check(reconnect && fixture.getBoolean("upgrade") && !target.owner())
                    val start=op=="upgradeStart"
                    if(start) {
                        val id=requireNotNull(c.pendingRequest())
                        // A previous APK can accept directly. Newer builds require
                        // a separate check. Always exercise the installed candidate below.
                        if(c.sync(request=id)!="Parent access granted"){
                            check(!c.active() && c.prepareParentAccess(id).invoke()=="Parent access granted")
                        }
                    }
                    check(c.pendingRequest()==null && prefs.getBoolean("recoveryPassword",false))
                    if(start || fixture.getBoolean("beforeAgent")) {
                        check(c.active() && prefs.getInt("minutes",0)==2)
                        checkpoint("session",start,prefs.getLong("start",-1).toString())
                    } else check(!c.active())
                    checkpoint("upgrade",start,
                        *listOf("verifier","salt","id","proof","hosts").map {
                            requireNotNull(prefs.getString(it,null))
                        }.toTypedArray())
                    if(op=="upgradeEnd") {
                        c.session(0)
                        check(!c.active() && c.sync().startsWith("Received policy"))
                    }
                }
                "approvalUi" -> {
                    check(reconnect && fixture.getBoolean("upgrade") && !target.owner())
                    val id=requireNotNull(c.pendingRequest())
                    check(c.sync(request=id).startsWith("Approved.") && !c.active())
                    val inst=InstrumentationRegistry.getInstrumentation()
                    val screen=inst.startActivitySync(android.content.Intent(target,Main::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as Main
                    fun idle(){
                        val deadline=android.os.SystemClock.elapsedRealtime()+30000
                        while(true){
                            var ready=false
                            inst.runOnMainSync { ready=!screen.busy && screen.hasWindowFocus() }
                            if(ready)return
                            check(android.os.SystemClock.elapsedRealtime()<deadline)
                            Thread.sleep(100)
                        }
                    }
                    try {
                        idle()
                        // Interrupt in the submission turn. Even a fast TLS response
                        // cannot finish on the main thread before the callbacks.
                        for(action in listOf("focus","pause","accept")){
                            var submitted=false
                            inst.runOnMainSync {
                                screen.checkParentAccess(id)
                                submitted=screen.busy
                                if(action=="focus"){
                                    screen.onWindowFocusChanged(false)
                                    screen.onWindowFocusChanged(true)
                                }else if(action=="pause"){
                                    inst.callActivityOnPause(screen)
                                    inst.callActivityOnResume(screen)
                                }
                            }
                            check(submitted)
                            idle()
                            check(c.active()==(action=="accept"))
                            if(action!="accept")check(c.pendingRequest()==id)
                        }
                    }finally{
                        inst.runOnMainSync { screen.finish() }
                    }
                    check(c.pendingRequest()==null && c.active())
                    c.session(0)
                    check(!c.active() && c.sync(request=id)=="Approval request expired")
                }
                "shortenedApproval", "withdrawnApproval" -> {
                    val id=requireNotNull(c.pendingRequest())
                    check(c.prepareParentAccess(id).invoke()=="Approval expired. Request access again.")
                    check(!c.active() && c.pendingRequest()==null)
                    check(c.policy().getInt("onlineMinutes")==1)
                }
                "accept" -> {
                    val id=requireNotNull(prefs.getString("request",null))
                    check(c.sync(request=id).startsWith("Approved.") && !c.active())
                    val finish=c.prepareParentAccess(id)
                    check(!c.active() && finish()=="Parent access granted" && c.active())
                    c.session(0)
                    check(finish()=="Approval request expired" && !c.active())
                    check(c.sync(request=id)=="Approval request expired")
                    check(!c.active())
                }
                "credentialUnavailable" -> {
                    // Hide the fixture credential from this context only. Never modify the key.
                    val masked=object:ContextWrapper(c) {
                        override fun getSharedPreferences(name:String,mode:Int):android.content.SharedPreferences {
                            val source=c.getSharedPreferences(name,mode)
                            return object:android.content.SharedPreferences by source {
                                override fun getString(key:String?,defValue:String?)=
                                    if(key=="proof")null else source.getString(key,defValue)
                            }
                        }
                    }
                    val saved=c.policy().toString()
                    val original=requireNotNull(prefs.getString("id",null))
                    check(!c.active() && masked.sync().startsWith("Sync unavailable"))
                    c.session(1)
                    try {
                        check(masked.sync().startsWith("Phone credential unavailable"))
                        check(runCatching { masked.restartPairing() }.isFailure)
                        check(runCatching { masked.renewConfirmation() }.isFailure)
                    } finally { c.session(0) }
                    check(saved==c.policy().toString() && original==prefs.getString("id",null))
                    check(prefs.contains("proof") && !c.active())
                }
                "periodReport" -> {
                    check(periodReport && !c.active() && c.owner() && !prefs.getBoolean("managedKiosk",false))
                    val kiosk=KioskSupervisor(c)
                    val pkg="org.example.kidsfixture"
                    val admin=android.content.ComponentName(c,Admin::class.java)
                    val dpm=c.getSystemService(android.app.admin.DevicePolicyManager::class.java)
                    check(kiosk.exactAccess() && !c.packageManager.isPackageSuspended(pkg))
                    check(!dpm.isUninstallBlocked(admin,pkg) && dpm.getLockTaskPackages(admin).isEmpty())
                    val revision=fixture.getLong("revision")
                    try {
                        check(c.sync().startsWith("Received policy"))
                        check(c.policy().getLong("revision")==revision && c.policy().getString("currentPeriod")=="Everyday")
                        c.session(1)
                        kiosk.configure(true)
                        c.session(0)
                        check(dpm.isUninstallBlocked(admin,pkg) && dpm.isLockTaskPermitted(pkg))
                        val am=c.getSystemService(android.app.ActivityManager::class.java)
                        val locked=android.app.ActivityManager.LOCK_TASK_MODE_LOCKED
                        val ready=android.os.SystemClock.elapsedRealtime()+5000
                        while(am.lockTaskModeState!=locked && android.os.SystemClock.elapsedRealtime()<ready)Thread.sleep(100)
                        check(am.lockTaskModeState==locked)
                        val activity=android.content.Intent().setClassName(pkg,"android.app.Activity")
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        c.startActivity(activity,android.app.ActivityOptions.makeBasic().setLockTaskEnabled(true).toBundle())
                        check(c.sync().startsWith("Received policy"))
                        val weekly=fixture.optBoolean("weekly")
                        if(weekly)check(c.policy().getJSONArray("breaks").length()==1)
                        // From here on the test only watches. The parent service
                        // signals receipt after seeing Android's new suspension.
                        val receipt=target.getFileStreamPath("period-received")
                        val deadline=android.os.SystemClock.elapsedRealtime()+75000
                        while(!receipt.exists() && android.os.SystemClock.elapsedRealtime()<deadline)Thread.sleep(200)
                        check(receipt.exists() && receipt.delete())
                        synchronized(transportLock){
                            check(c.policy().getLong("revision")==revision && !c.active())
                            check(c.policy().getString("currentPeriod")==if(weekly)"Everyday" else "School")
                            check(c.packageManager.isPackageSuspended(pkg) && !dpm.isLockTaskPermitted(pkg))
                            check(dpm.isUninstallBlocked(admin,pkg)==weekly && am.lockTaskModeState==locked)
                            val dialer=c.getSystemService(android.telecom.TelecomManager::class.java).defaultDialerPackage
                            check(dpm.isLockTaskPermitted(requireNotNull(dialer)))
                        }
                        if(fixture.optBoolean("exception")){
                            check(weekly && c.scheduleTarget()?.scope=="break:0")
                            val screen=fixture.optBoolean("requestScreen")
                            if(screen) ManagedPinTest().requestScheduleFromHome()
                            else check(c.askForSchedule()=="Waiting for a parent")
                            // Wait for a decision through Home or the open Agent.
                            val limit=android.os.SystemClock.elapsedRealtime()+20000
                            while(c.scheduleState()?.granted!=true && android.os.SystemClock.elapsedRealtime()<limit)
                                Thread.sleep(200)
                            synchronized(transportLock){
                                check(c.scheduleState()?.granted==true)
                                check(c.policy().getLong("revision")==revision && !c.active())
                                check(am.lockTaskModeState==locked && dpm.isLockTaskPermitted(pkg))
                                check(!c.packageManager.isPackageSuspended(pkg))
                            }
                        }
                    } finally {
                        c.session(1)
                        if(prefs.getBoolean("managedKiosk",false))kiosk.configure(false)
                        c.session(0)
                    }
                    check(!c.packageManager.isPackageSuspended(pkg) && dpm.getLockTaskPackages(admin).isEmpty())
                }
                "coldOffline","coldReceipt" -> {
                    check(reconnect && target.applicationContext is AgentApplication && !c.active())
                    val jobs=c.getSystemService(android.app.job.JobScheduler::class.java)
                    val revision=fixture.getLong("revision")
                    if(op=="coldOffline"){
                        check(target.getSystemService(android.net.ConnectivityManager::class.java).activeNetwork==null)
                        check(c.policy().getLong("revision")<revision && c.smsPeriods().length()==1)
                        val deadline=android.os.SystemClock.elapsedRealtime()+5000
                        while(jobs.getPendingJob(73)==null && android.os.SystemClock.elapsedRealtime()<deadline)
                            Thread.sleep(100)
                        val waiting=requireNotNull(jobs.getPendingJob(73))
                        check(waiting.isPersisted && !waiting.isPeriodic && waiting.requiredNetwork!=null)
                        check(waiting.service.className==SyncJob::class.java.name)
                    }else{
                        check(c.policy().getLong("revision")==revision)
                        check(c.smsPeriods().length()==0 && c.policy().getString("texting")=="off")
                        check(target.getSystemService(android.net.ConnectivityManager::class.java).activeNetwork!=null)
                    }
                }
                "autoReconnect" -> {
                    check(reconnect && target.applicationContext is AgentApplication)
                    val networks=target.getSystemService(android.net.ConnectivityManager::class.java)
                    check(networks.activeNetwork==null && !c.active())
                    val revision=fixture.getLong("revision")
                    check(c.policy().getLong("revision")<revision && c.smsPeriods().length()==1)
                    target.openFileOutput("offline-ready",0).use { it.write(1) }
                    val deadline=android.os.SystemClock.elapsedRealtime()+65000
                    while(c.policy().getLong("revision")<revision && android.os.SystemClock.elapsedRealtime()<deadline)
                        Thread.sleep(200)
                    check(c.policy().getLong("revision")==revision)
                    check(!c.active() && c.smsPeriods().length()==0 && !c.policy().textingMode().send)
                    // Keep the test TLS provider alive through the automatic receipt.
                    synchronized(transportLock) { check(c.policy().getString("texting")=="off") }
                    c.ensurePeriodicSync()
                    val jobs=c.getSystemService(android.app.job.JobScheduler::class.java)
                    val job=requireNotNull(jobs.getPendingJob(72))
                    check(job.isPersisted && job.isPeriodic && job.intervalMillis==900000L)
                    check(job.service.className==SyncJob::class.java.name)
                    c.ensurePeriodicSync()
                    check(jobs.getPendingJob(72)==job)
                }
                "historySave","historyOffline","historyResume" -> {
                    fun grant():Long {
                        val current=c.policy()
                        check(current.getString("texting")=="receive" && !c.active())
                        val number=current.getJSONArray("numbers").getString(0)
                        return c.smsPeriods(current).getLong(number)
                    }
                    val before=grant()
                    fun verify(saved:Boolean)=checkpoint("offline-policy",saved,
                        prefs.getString("policy",null)!!,prefs.getString("studio",null)!!,
                        prefs.getString("addressBook",null)!!,grant().toString())
                    verify(op=="historySave")
                    if(op=="historyOffline"){
                        check(c.sync().startsWith("Unavailable"))
                        verify(false)
                    }
                    if(op=="historyResume"){
                        check(c.sync().startsWith("Received policy"))
                        check(c.policy().getLong("revision")==fixture.getLong("revision"))
                        val resumed=grant()
                        check((resumed!=before)==fixture.getBoolean("interrupted"))
                        check(c.sync().startsWith("Received policy") && grant()==resumed)
                    }
                }
                "observeLauncher" -> {
                    check(reconnect && !target.owner() && !c.active())
                    val number=fixture.getString("number")
                    check(c.smsPeriods().has(number))
                    check(target.getFileStreamPath("watch-$run").createNewFile())
                    val end=android.os.SystemClock.elapsedRealtime()+80000
                    while(c.smsPeriods().has(number)){
                        check(android.os.SystemClock.elapsedRealtime()<end)
                        Thread.sleep(200)
                    }
                    check(c.policy().getJSONArray("numbers").length()==0)
                    check(org.json.JSONArray(requireNotNull(c.visibleDirectory(c.policy()))).length()==0)
                    check(target.getFileStreamPath("withdrawn-$run").createNewFile())
                    if(fixture.optBoolean("reapprove")){
                        while(!c.smsPeriods().has(number)){
                            check(android.os.SystemClock.elapsedRealtime()<end)
                            Thread.sleep(200)
                        }
                        check(target.getFileStreamPath("readmitted-$run").createNewFile())
                    }
                    while(!target.getFileStreamPath("done-$run").exists()){
                        check(android.os.SystemClock.elapsedRealtime()<end)
                        Thread.sleep(200)
                    }
                }
                "hostedRemoved" -> {
                    check(c.sync().startsWith("Received policy"))
                    val policy=c.policy()
                    val number=fixture.getString("number")
                    check(policy.getJSONArray("numbers").length()==0)
                    check(!policy.getJSONObject("contactAudience").has(number))
                    check(!c.smsPeriods(policy).has(number))
                    check(org.json.JSONArray(requireNotNull(c.visibleDirectory(policy))).length()==0)
                }
                "hostedGroup" -> {
                    check(c.sync().startsWith("Received policy"))
                    if(fixture.has("homeCountry")) {
                        check(c.prefs().getString("contactCountry",null)==fixture.getString("homeCountry"))
                    }
                    val policy=c.policy()
                    val number=policy.getJSONArray("numbers").getString(0)
                    val audience=policy.getJSONObject("contactAudience")
                    val included=fixture.getBoolean("included")
                    check(audience.has(number)==included)
                    check(c.smsPeriods(policy).has(number)==included)
                    val directory=org.json.JSONArray(requireNotNull(c.visibleDirectory(policy)))
                    check(directory.length()==if(included) 1 else 0)
                    if(included)check(directory.getJSONObject(0).getString("number")==number)
                    if(fixture.has("expectedName")){
                        val entry=directory.getJSONObject(0)
                        check(entry.getString("name")==fixture.getString("expectedName"))
                        check(entry.getString("address")==fixture.getString("expectedAddress"))
                    }
                    check(!policy.textingMode().send)
                    check(policy.getString("texting")=="receive")
                    val period=policy.getString("currentPeriod")
                    if(fixture.optBoolean("scheduled"))
                        check(period=="Morning" || period=="Afternoon")
                    else check(period=="Everyday")
                }
                "manualText","offlineText" -> {
                    val online=op=="manualText"
                    check(c.sync().startsWith(if(online)"Received policy" else "Unavailable"))
                    val p=c.policy()
                    val plan=p.getJSONObject("textPlan")
                    val original=plan.toString()
                    val sending=fixture.getBoolean("sending")
                    fun verify(temporary:Boolean){
                        val access=c.textAccess(p)
                        check(access.getString("name")==if(temporary)"Temporary" else "Everyday")
                        val send=if(sending==temporary)1 else 0
                        check(access.getJSONObject("send").length()==send)
                        check(access.getJSONObject("receive").length()==1-send)
                        check(!c.active() && plan.toString()==original)
                    }
                    verify(true)
                    if(!online){
                        val until=android.os.SystemClock.elapsedRealtime()+65000
                        while(c.overrideState(plan)!=OverrideState.SCHEDULED){
                            check(android.os.SystemClock.elapsedRealtime()<until)
                            val access=c.textAccess(p)
                            check(access.getJSONObject("send").length()+access.getJSONObject("receive").length()<=1)
                            Thread.sleep(150)
                        }
                        verify(false)
                    }
                }
                "studioSibling" -> {
                    check(c.sync().startsWith("Received policy"))
                    check(!prefs.contains("studio") && !c.policy().has("currentPeriod"))
                }
                "studio","studioOffline" -> {
                    if(op=="studio"){
                        check(c.sync().startsWith("Received policy"))
                        check(c.sync().startsWith("Received policy"))
                    }else check(c.sync().startsWith("Unavailable"))
                    val plan=JSONObject(requireNotNull(prefs.getString("studio",null)))
                    fun at(hour:Int)=JSONObject(requireNotNull(prefs.getString("policy",null)))
                        .projectStudio(plan,java.time.ZonedDateTime.parse("2026-01-05T00:00:00Z").withHour(hour))
                    val morning=at(7)
                    check(morning.getString("texting")=="receive")
                    check(morning.getJSONObject("contactAudience").length()==1)
                    check(morning.getJSONObject("apps").getString("com.apple.android.music")=="allow")
                    check(morning.getJSONArray("childControls").length()==6)
                    check(morning.getJSONObject("calendarRules").has("Family"))
                    val school=at(8)
                    check(school.getString("currentPeriod")=="School" && school.getString("texting")=="off")
                    check(school.getJSONArray("childControls").length()==0)
                    check(school.getJSONObject("calendarRules").length()==0)
                    check(school.getJSONObject("apps").getString("com.apple.android.music")=="block")
                    check(school.getJSONObject("apps").getString("com.google.android.apps.classroom")=="allow")
                    check(school.getJSONObject("apps").getString("io.homeassistant.companion.android")=="hide")
                    check(at(15).toString()==morning.toString() && !c.active())
                }
                "offline","revoked" -> {
                    if(op=="offline")check(c.policy().getInt("weekday")==fixture.getInt("expected"))
                    val saved=c.policy().toString()
                    check(c.sync().startsWith("Unavailable"))
                    check(c.policy().toString()==saved && !c.active())
                }
                else -> error("Unexpected fixture step")
            }
        } finally {
            HttpsURLConnection.setDefaultSSLSocketFactory(previous)
        }
    }
}
