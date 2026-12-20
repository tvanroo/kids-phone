package org.kidsphone.launcher

import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.*
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*

class Home:ComponentActivity(){
    private var page by mutableStateOf("Home")
    private var state by mutableStateOf(Snapshot())
    private var lines by mutableStateOf(emptyList<String>())
    private fun refresh(){
        val next=if(getSystemService(android.os.UserManager::class.java).isUserUnlocked) snapshot() else Snapshot()
        if(next.parent!=state.parent || next.periods.toString()!=state.periods.toString()){
            lines=emptyList()
            page="Home"
        }
        state=next
        val allowed=getSystemService(DevicePolicyManager::class.java).isLockTaskPermitted(packageName)
        val locked=getSystemService(android.app.ActivityManager::class.java).lockTaskModeState ==
            android.app.ActivityManager.LOCK_TASK_MODE_LOCKED
        if(allowed && !state.parent && !locked && hasWindowFocus()){
            runCatching{startLockTask()}
        }else if(locked && state.parent){
            runCatching{stopLockTask()}
        }
    }
    override fun onResume(){super.onResume();refresh()}
    override fun onStop(){page="Home";lines=emptyList();super.onStop()}
    private fun readView(name:String):List<String> {
        if(name=="Messages") return messages()
        if(name=="Contacts"){
            val phones=ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            return contentResolver.query(phones,arrayOf("display_name","data1"),null,null,"display_name")?.use{c->
                buildList { while(c.moveToNext()) add(c.getString(0).orEmpty()+"\n"+c.getString(1).orEmpty()) }
            }?:emptyList()
        }
        val now=System.currentTimeMillis()
        return CalendarContract.Instances.query(contentResolver,arrayOf("begin","title"),now,now+30L*86400000).use{c->
            buildList {while(c.moveToNext())add(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(c.getLong(0)))+"\n"+c.getString(1).orEmpty())}
        }
    }
    override fun onCreate(b:Bundle?){
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val roles=getSystemService(RoleManager::class.java)
        setContent {
            val role=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){refresh()}
            val permissions=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){refresh()}
            var notice by remember(state.parent) {mutableStateOf("")}
            var clock by remember{mutableStateOf("")}
            LaunchedEffect(Unit){
                while(true){
                    refresh()
                    clock=LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
                    delay(1000)
                }
            }
            val title=page
            BackHandler(title!="Home"){page="Home";lines=emptyList()}
            LaunchedEffect(title,state.parent){
                while(title!="Home" && title==page){
                    val result=withContext(Dispatchers.IO){runCatching{readView(title)}.getOrElse{listOf("Access required in parent setup")}}
                    refresh()
                    if(page==title)lines=result
                    delay(if(title=="Messages")2000 else 30000)
                }
            }
            MaterialTheme(colorScheme=lightColorScheme(primary=Color(0xff155a51),background=Color(0xfff4f6ef))){
                Surface(modifier=Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
                    Column(Modifier.systemBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp), verticalArrangement=Arrangement.spacedBy(12.dp)){
                        Text(if(state.parent)"PARENT MODE" else "KIDS PHONE",letterSpacing=2.sp)
                        Text(if(title=="Home")clock else title,fontSize=44.sp)
                        if(title=="Home"){
                            Text("Family location sharing · status unknown")
                            Button(onClick={runCatching{startActivity(Intent(Intent.ACTION_DIAL))}.onFailure{notice="Dialer unavailable"}},modifier=Modifier.fillMaxWidth().height(68.dp)){Text("Phone",fontSize=22.sp)}
                            listOf("Messages","Contacts","Calendar").forEach { item->
                                val granted=when(item){
                                    "Messages"->roles.isRoleHeld(RoleManager.ROLE_SMS)
                                    else->checkSelfPermission("android.permission.READ_"+item.uppercase())==0
                                }
                                OutlinedButton(modifier=Modifier.fillMaxWidth().height(58.dp),shape=RoundedCornerShape(18.dp),
                                    onClick={
                                        notice=""
                                        if(granted)page=item
                                        else if(!state.parent)notice="Ask a parent to finish setup"
                                        else if(item=="Messages")role.launch(roles.createRequestRoleIntent(RoleManager.ROLE_SMS))
                                        else permissions.launch(arrayOf("android.permission.READ_"+item.uppercase()))
                                    }){Text(item,fontSize=20.sp)}
                            }
                            val apps=state.settings.optJSONObject("apps")
                            apps?.keys()?.asSequence()?.filter{apps.optString(it)=="allow"}?.forEach{pkg->
                                val app=packageManager.getLaunchIntentForPackage(pkg)
                                if(app!=null)Button(onClick={if(snapshot().settings.optJSONObject("apps")?.optString(pkg)=="allow")startActivity(app)}){Text(app.resolveActivityInfo(packageManager,0)?.loadLabel(packageManager)?.toString()?:pkg)}
                            }
                            if(state.parent && !roles.isRoleHeld(RoleManager.ROLE_HOME))TextButton(onClick={role.launch(roles.createRequestRoleIntent(RoleManager.ROLE_HOME))}){Text("Set home app")}
                            TextButton(onClick={startActivity(Intent().setClassName("org.kidsphone.agent","org.kidsphone.agent.Main"))}){Text("Parent access")}
                            Text(notice)
                        }else{
                            TextButton(onClick={page="Home";lines=emptyList()}){Text("Back home")}
                            if(title=="Messages"){
                                var address by remember {mutableStateOf("")}
                                var body by remember {mutableStateOf("")}
                                OutlinedTextField(address,{address=it},singleLine=true,label={Text("Phone number")})
                                OutlinedTextField(body,{body=it},label={Text("Text message")})
                                Button(onClick={runCatching{send(address,body)}.onSuccess{body="";notice="Submitted"}.onFailure{notice="Unable to send. Check the approved number."}}){Text("Send")}
                                Text(notice)
                            }
                            if(lines.isEmpty())Text("Nothing to show")
                            lines.forEach { entry -> Text(entry,modifier=Modifier.padding(vertical=8.dp));HorizontalDivider() }
                        }
                    }
                }
            }
        }
    }
}
