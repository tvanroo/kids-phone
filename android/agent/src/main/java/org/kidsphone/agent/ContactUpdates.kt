package org.kidsphone.agent

import android.content.Context
import android.os.SystemClock
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.json.JSONArray
import org.json.JSONObject

/** One read-only wait per process. Never block a normal sync or hold an Activity. */
internal object ContactUpdates {
    @Volatile private var visible = false
    @Volatile private var until = 0L
    private var running = false
    @Volatile private var launcherUntil = 0L

    // The signed Launcher refreshes once a second. Expire even if its process
    // dies without a lifecycle callback. Passive SMS reads never renew this.
    fun launcherVisible(context: Context) {
        if (!context.prefs().contains("contactStamp") || !context.prefs().contains("policy")) return
        launcherUntil = SystemClock.elapsedRealtime() + 6000L
        start(context.applicationContext)
    }

    fun screen(context: Context, open: Boolean) {
        visible = open
        if (open) start(context.applicationContext)
    }

    fun received(context: Context, data: JSONObject, hostIndex: Int) {
        val contacts = data.optJSONArray("addressBook") ?: return
        val stamp = data.optString("contactStamp")
        if (stamp.length != 64) return
        val previous = context.prefs().getString("contactStamp", null)
        context.prefs().edit().putString("contactStamp", stamp).putInt("contactHost", hostIndex).apply()
        val pending = (0 until contacts.length()).any { contacts.getJSONObject(it).optBoolean("pending") }
        if (!pending) until = 0L
        else if (stamp != previous) until = SystemClock.elapsedRealtime() + 600_000
        start(context.applicationContext)
    }

    private fun needed() = visible || SystemClock.elapsedRealtime() < maxOf(until, launcherUntil)

    @Synchronized private fun start(app: Context) {
        if (running || !needed()) return
        running = true
        kotlin.concurrent.thread(name="Contact updates", isDaemon=true) {
            try {
                var delay = 2000L
                while (needed()) {
                    val pref = app.prefs()
                    if (app.active() || !pref.contains("policy")) break
                    val stamp = pref.getString("contactStamp", null) ?: break
                    val started = SystemClock.elapsedRealtime()
                    val changed = runCatching { waitForChange(app, stamp) }.getOrNull()
                    if (!needed()) break
                    if (changed == false) {
                        // Some preview servers return immediately instead of long polling.
                        val remaining = 4000L - (SystemClock.elapsedRealtime() - started)
                        if (remaining > 0) Thread.sleep(remaining)
                        delay = 2000L
                        continue
                    }
                    // Retry a normal sync on connection loss so the alternate HA address can take over.
                    if (changed == null) Thread.sleep(delay)
                    if (!needed()) break
                    runCatching {
                        synchronized(transportLock) {
                            if (!app.active() && pref.contains("policy") && pref.getString("contactStamp", null)==stamp)
                                // Report the new revision even if this edit clears the last pending request.
                                app.catchUpFromListener()
                        }
                    }
                    if (pref.getString("contactStamp", null)==stamp) {
                        if (changed == true) Thread.sleep(delay)
                        delay = (delay*2).coerceAtMost(60_000L)
                    } else delay = 2000L
                }
            } finally {
                synchronized(this) {
                    running = false
                    if (needed() && !app.active() && app.prefs().contains("contactStamp") && app.prefs().contains("policy"))
                        start(app)
                }
            }
        }
    }

    private fun waitForChange(app: Context, stamp: String): Boolean {
        val prefs = app.prefs()
        val id = requireNotNull(prefs.getString("id", null))
        val proof = DeviceProof.open(id, requireNotNull(prefs.getString("proof", null)))
        val host = JSONArray(prefs.getString("hosts", "[]")).getString(prefs.getInt("contactHost", 0))
        val connection = URL("$host/api/kids_phone/sync").openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 4500
            connection.readTimeout = 26000
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("X-Device", id)
            connection.setRequestProperty("X-Device-Proof", proof)
            val body = JSONObject().put("contactWait", stamp).toString().toByteArray()
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            check(connection.responseCode == 200)
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() }).getBoolean("changed")
        } finally { connection.disconnect() }
    }
}
