package org.kidsphone.agent

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Disposable offline fixtures only. No production pairing or carrier submission. */
class ContactPrivacyTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val c=inst.targetContext

    private fun screen():List<AccessibilityNodeInfo> = buildList {
        fun visit(node:AccessibilityNodeInfo?) {
            if(node==null || node.packageName!=c.packageName)return
            add(node)
            for(i in 0 until node.childCount) visit(node.getChild(i))
        }
        visit(inst.uiAutomation.rootInActiveWindow)
    }

    private fun awaitScreen(ready:(List<AccessibilityNodeInfo>)->Boolean):List<AccessibilityNodeInfo> {
        val end=SystemClock.elapsedRealtime()+10000
        do {
            val nodes=screen()
            if(ready(nodes))return nodes
            SystemClock.sleep(180)
        } while(SystemClock.elapsedRealtime()<end)
        error("Missing contact request screen")
    }

    @Test fun countryChangeDuringContactEntry() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("contactDraft")=="yes")
        val prefs=c.prefs()
        check(android.os.Build.MODEL.contains("sdk") && !c.owner() && !c.active())
        check(!prefs.contains("hosts") && prefs.getBoolean("fixture",false))
        check(prefs.edit().putString("contactCountry","US").putString("addressBook","[]").commit())
        val activity=inst.startActivitySync(Intent(c,Main::class.java).putExtra("showContacts",true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        fun tap(label:String) {
            val nodes=awaitScreen { list ->
                if(list.any { it.text?.toString()==label && it.isVisibleToUser })true
                else {
                    list.firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    false
                }
            }
            var node=nodes.first { it.text?.toString()==label }
            while(!node.isClickable)node=requireNotNull(node.parent)
            check(node.isEnabled && node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        }
        fun enter(index:Int,value:String) {
            val fields=awaitScreen { list -> list.count { it.isEditable }>=2 }.filter { it.isEditable }
            check(fields[index].performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)
            }))
        }
        fun preview(text:String)=awaitScreen { list -> list.any { it.text?.contains(text)==true } }
        try {
            tap("Add a friend")
            enter(0,"Example")
            enter(1,"2025550191")
            preview("+1 202-555-0191")
            check(prefs.edit().putString("contactCountry","GB").commit())
            val changed=preview("Home country changed")
            check(changed.any { it.text?.contains("+1 202-555-0191")==true })
            enter(1,"")
            preview("Home · GB")
            enter(1,"02079460123")
            preview("+44 20 7946 0123")
            check(prefs.edit().putString("contactCountry","US").commit())
            preview("Home country changed")
            tap("Save and ask a parent")
            preview("Saved on this phone")
            val draft=JSONObject(requireNotNull(prefs.getString("outgoingContact",null)))
            check(draft.getString("number")=="+"+"442079460123" && draft.getString("name")=="Example")
            check(!c.smsPeriods().has(draft.getString("number")))
        } finally {
            inst.runOnMainSync { activity.finish() }
            inst.waitForIdleSync()
            check(prefs.edit().remove("contactCountry").remove("addressBook").remove("outgoingContact").commit())
        }
    }

    @Test fun requestDoesNotRevealPriorTraffic() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("syntheticInbox")=="yes")
        val prefs=c.prefs()
        check(android.os.Build.MODEL.contains("sdk") && !c.owner() && !c.active())
        check(!prefs.contains("hosts") && prefs.getBoolean("fixture",false))
        val original=c.policy()
        check(original.getLong("revision")==3L)
        val rule=JSONObject().put("enabled",true).put("expires",30).put("minutes",5)
        val enabled=JSONObject(original.toString()).put("requests",JSONObject().put("contact",rule))
        // No endpoints or device identity. Exercise local submission without sending any data.
        check(prefs.edit().putString("policy",enabled.toString()).putString("hosts","[]").commit())
        try {
            val results=listOf("+1"+"2025550101","+1"+"2025550199").map { number ->
                check(prefs.edit().remove("contactState").commit())
                val activity=inst.startActivitySync(Intent(c,Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                try {
                    val label="Ask to text this number"
                    val nodes=awaitScreen { list ->
                        if(list.any { it.text?.toString()==label })true
                        else {
                            list.firstOrNull { it.isScrollable }
                                ?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                            false
                        }
                    }
                    val input=nodes.single { it.isEditable && !it.isPassword }
                    check(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,number)
                    }))
                    // Compose can expose the updated text before it enables the button.
                    fun enabledButton(nodes:List<AccessibilityNodeInfo>):AccessibilityNodeInfo? {
                        var node=nodes.singleOrNull { it.text?.toString()==label } ?: return null
                        while(!node.isClickable)node=node.parent ?: return null
                        return node.takeIf { it.isEnabled }
                    }
                    val ready=awaitScreen { list ->
                        list.any { it.isEditable && it.text?.contains(number)==true } &&
                            enabledButton(list)!=null
                    }
                    check(requireNotNull(enabledButton(ready)).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    val pending=awaitScreen { list ->
                        list.any { it.text?.contains("Requested texting with "+number)==true } &&
                            list.any { it.text?.contains("Unavailable")==true }
                    }
                    check(c.contactState()?.number==number && !c.smsPeriods().has(number))
                    pending.map { it.text?.toString().orEmpty()+"|"+it.contentDescription?.toString().orEmpty() }
                        .filter { it!="|" }.map { it.replace(number,"<number>") }
                } finally {
                    inst.runOnMainSync { activity.finish() }
                    inst.waitForIdleSync()
                }
            }
            check(results.first()==results.last())
        } finally {
            check(prefs.edit().remove("hosts").remove("contactState").putString("policy",original.toString()).commit())
        }
    }
}
