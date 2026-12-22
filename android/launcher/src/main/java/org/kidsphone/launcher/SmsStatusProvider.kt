package org.kidsphone.launcher

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Bundle

/** The agent cannot query RoleManager as the launcher. Return only current access flags. */
class SmsStatusProvider:ContentProvider() {
    override fun onCreate()=true

    override fun call(method:String,arg:String?,extras:Bundle?):Bundle {
        val c=requireNotNull(context)
        c.enforceCallingPermission("org.kidsphone.POLICY","Restricted")
        check(callingPackage=="org.kidsphone.agent" && method=="smsStatus" && arg==null && extras==null)
        c.requireAgent()
        val identity=Binder.clearCallingIdentity()
        try {
            fun granted(permission:String)=c.checkSelfPermission(permission)==PackageManager.PERMISSION_GRANTED
            return Bundle().apply {
                val holder=c.holdsSmsRole()
                putBoolean("sms",holder)
                if(holder)smsLineSelected()?.let { putBoolean("smsLine",it) }
                putBoolean("smsRead",granted(Manifest.permission.READ_SMS))
                putBoolean("smsReceive",granted(Manifest.permission.RECEIVE_SMS))
                putBoolean("smsSend",granted(Manifest.permission.SEND_SMS))
            }
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    override fun query(u:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?)=null
    override fun getType(u:Uri)=null
    override fun insert(u:Uri,v:ContentValues?)=null
    override fun delete(u:Uri,s:String?,a:Array<out String>?)=0
    override fun update(u:Uri,v:ContentValues?,s:String?,a:Array<out String>?)=0
}
