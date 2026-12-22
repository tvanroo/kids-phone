"""Exercise inbound SMS on a disposable, unpaired KidsPair AVD. Never send carrier SMS."""
import argparse
import re
import secrets
import subprocess
import time
from xml.etree import ElementTree

AGENT="org.kidsphone.agent"
LAUNCHER="org.kidsphone.launcher"
ROLE="android.app.role.SMS"
SERIAL="emulator-5588"


def adb(*args):
    result=subprocess.run(["adb","-s",SERIAL,*args],capture_output=True,timeout=60)
    if result.returncode:
        raise RuntimeError("Test emulator operation failed")
    return result.stdout.decode(errors="replace")


def fixture(name, *args):
    output=adb("shell","am","instrument","-w","-e","class",AGENT+"."+name,
               *args,AGENT+".test/androidx.test.runner.AndroidJUnitRunner")
    if "OK (1 test)" not in output:
        raise RuntimeError("Expected a clean agent test fixture")


def access(phase):
    output=adb("shell","am","instrument","-w","-e","class",LAUNCHER+".SmsAccessTest",
               "-e","smsPhase",phase,LAUNCHER+".test/androidx.test.runner.AndroidJUnitRunner")
    if "OK (1 test)" not in output:
        raise RuntimeError("SMS access check failed in "+phase)


def sms_holder():
    dump=adb("shell","dumpsys","role")
    match=re.search(r"name=android[.]app[.]role[.]SMS\s+(?:fallback_enabled=(?:true|false)\s+)?holders=([^\n]*)",dump)
    if not match:
        raise RuntimeError("Cannot determine SMS role holder")
    return match[1].strip()


def role(enable):
    adb("shell","cmd","role","add-role-holder" if enable else "remove-role-holder",ROLE,LAUNCHER)
    for _ in range(10):
        if (LAUNCHER in sms_holder().split(","))==enable:
            return
        time.sleep(.5)
    raise RuntimeError("Could not confirm SMS role state")


def screen(*required, forbidden=()):
    for _ in range(6):
        raw=adb("exec-out","uiautomator","dump","/dev/tty")
        if "</hierarchy>" not in raw:
            continue
        tree=ElementTree.fromstring(raw.split("</hierarchy>")[0]+"</hierarchy>")
        nodes=[n for n in tree.iter("node") if n.get("package")==LAUNCHER]
        visible="\n".join(n.get("text","") for n in nodes)
        if any(label in visible for label in forbidden):
            raise RuntimeError("Unexpected content on the child screen")
        if all(label in visible for label in required):
            return nodes
        time.sleep(.5)
    raise RuntimeError("Expected launcher screen did not appear")


def open_messages():
    adb("shell","am","start","-W","-n",LAUNCHER+"/.Home")
    nodes=screen("Messages")
    button,=(n for n in nodes if n.get("text")=="Messages")
    x,y,right,bottom=map(int,re.findall(r"\d+",button.get("bounds")))
    adb("shell","input","tap",str((x+right)//2),str((y+bottom)//2))


def type_draft(marker):
    # Enter only a body. Leave the recipient empty and never press Send.
    nodes=screen("Text message")
    fields=[n for n in nodes if n.get("class")=="android.widget.EditText"]
    if len(fields)!=2:
        raise RuntimeError("Expected the address and message fields")
    x,y,right,bottom=map(int,re.findall(r"\d+",fields[1].get("bounds")))
    adb("shell","input","tap",str((x+right)//2),str((y+bottom)//2))
    # On a cold start Android can drop the first key before the editor takes focus.
    for _ in range(5):
        fields=[n for n in screen("Text message") if n.get("class")=="android.widget.EditText"]
        if len(fields)==2 and fields[1].get("focused")=="true":
            break
    else:
        raise RuntimeError("Message body did not take focus")
    adb("shell","input","text",marker)
    screen(marker)


def check_directory(selection):
    args=("-e","directoryTest","disposable","-e","contacts",selection)
    fixture("DirectoryFixture",*args)
    output=adb("shell","am","instrument","-w","-e","class",LAUNCHER+".DirectoryAccessTest",
               *args,LAUNCHER+".test/androidx.test.runner.AndroidJUnitRunner")
    if "OK (1 test)" not in output:
        raise RuntimeError("Unexpected directory or texting access during "+selection)


def notification_keys():
    keys=set(adb("shell","cmd","notification","list").splitlines())
    if any(key.count("|")<4 for key in keys):
        raise RuntimeError("Unexpected Android notification list format")
    return keys


def silent_delivery(sender, marker):
    """Sample Android's active notifications and verify one read, seen inbox row."""
    if not re.fullmatch("[a-zA-Z0-9]+",marker):
        raise ValueError("Expected a synthetic marker")
    baseline=notification_keys()
    adb("emu","sms","send",sender,marker)
    deadline=time.monotonic()+20
    retained=None
    while time.monotonic()<deadline:
        added=notification_keys()-baseline
        if added:
            # Never print raw notification keys. Tags can contain phone numbers.
            sources={key.split("|")[1] for key in added}
            known={LAUNCHER:"Launcher",AGENT:"Agent","com.google.android.apps.messaging":"Google Messages",
                   "android":"Android","com.android.systemui":"System UI"}
            labels=sorted({known.get(pkg,"another app") for pkg in sources})
            raise RuntimeError("New active notification during restricted delivery from "+", ".join(labels))
        rows=adb("shell",f"""content query --uri content://sms/inbox --projection _id:read:seen --where "body='{marker}'" """)
        if "_id=" in rows:
            if rows.count("_id=")!=1 or "read=1" not in rows or "seen=1" not in rows:
                raise RuntimeError("Expected one read and seen restricted message")
            if retained is None:
                retained=time.monotonic()
            elif time.monotonic()-retained>=3:
                return
        elif retained is not None:
            raise RuntimeError("Restricted message disappeared")
        time.sleep(.25)
    raise RuntimeError("Restricted delivery did not stabilize")


def check_send_permission():
    """On a disposable SMS holder, remove only sending and check the child UI."""
    permission="android.permission.SEND_SMS"
    if LAUNCHER not in sms_holder().split(","):
        raise RuntimeError("Expected test SMS role holder")
    adb("shell","pm","revoke",LAUNCHER,permission)
    try:
        open_messages()
        screen("Read only", "check SMS permissions", forbidden=("Reply","Send","Text message","Phone number"))
    finally:
        adb("shell","pm","grant",LAUNCHER,permission)
    open_messages()
    screen("Send","Text message","Phone number",forbidden=("check SMS permissions",))


def check_shared_contacts():
    second="+1"+"2025550101"
    suffix=secrets.token_hex(3)
    print("Stage shared Contacts over directional texting rules",flush=True)
    check_directory("base")
    check_directory("parents")
    hidden="Excluded"+suffix
    silent_delivery(second,hidden)
    check_directory("friends")
    allowed="Included"+suffix
    adb("emu","sms","send",second,allowed)
    open_messages()
    screen("KIDS PHONE","From Second","Send",allowed,forbidden=(hidden,"Reply","Waiting"))
    # A visible sender can still be receive-only. Check the actual composer hint.
    fields=[n for n in screen("Phone number") if n.get("class")=="android.widget.EditText"]
    x,y,right,bottom=map(int,re.findall(r"\d+",fields[0].get("bounds")))
    adb("shell","input","tap",str((x+right)//2),str((y+bottom)//2))
    for _ in range(5):
        fields=[n for n in screen("Phone number") if n.get("class")=="android.widget.EditText"]
        if fields and fields[0].get("focused")=="true":
            break
        time.sleep(.25)
    else:
        raise RuntimeError("Recipient field did not take focus")
    adb("shell","input","text","00"+second[1:])
    screen("can’t text this number",forbidden=(hidden,"Reply"))
    check_directory("base")


def main():
    if adb("emu","avd","name").splitlines()[0]!="KidsPair":
        raise RuntimeError("Expected disposable KidsPair AVD")
    if adb("shell","getprop","ro.kernel.qemu").strip()!="1":
        raise RuntimeError("Expected an Android emulator")
    accounts=adb("shell","dumpsys","account").splitlines()
    if [line.strip() for line in accounts if line.strip().startswith("Accounts:")]!=["Accounts: 0"]:
        raise RuntimeError("Use only an emulator without accounts")
    if "no owners" not in adb("shell","dpm","list-owners"):
        raise RuntimeError("Expected ordinary test installation")
    fixture("OfflineTest")
    role(True)
    access("child")
    suffix=secrets.token_hex(3)
    visible,private,later=[name+suffix for name in ("Visible","Private","Later")]
    first,second="+1"+"2025550100","+1"+"2025550101"
    print("Stage child inbox",flush=True)
    # Isolate the restricted stimulus from any approved delivery.
    silent_delivery(second,private)
    adb("emu","sms","send",first,visible)
    open_messages()
    nodes=screen("KIDS PHONE",visible,"Reply",forbidden=(private,))
    button,=(n for n in nodes if n.get("text")=="Reply")
    x,y,right,bottom=map(int,re.findall(r"\d+",button.get("bounds")))
    adb("shell","input","tap",str((x+right)//2),str((y+bottom)//2))
    fields=[n for n in screen(first,forbidden=(private,)) if n.get("class")=="android.widget.EditText"]
    if len(fields)!=2 or fields[0].get("text")!=first or fields[1].get("text"):
        raise RuntimeError("Reply should select only the verified sender")
    # Reopen with no destination before typing a synthetic draft.
    open_messages()
    draft="Unsent"+suffix
    type_draft(draft)
    print("Stage family country change with open draft",flush=True)
    fixture("InboxFixture","-e","demoStep","homeUS")
    screen("KIDS PHONE","Phone",forbidden=(private,visible,draft,"Text message"))
    access("homeUS")
    open_messages()
    type_draft(draft)
    fixture("InboxFixture","-e","demoStep","homeGB")
    screen("KIDS PHONE","Phone",forbidden=(private,visible,draft,"Text message"))
    access("homeGB")
    open_messages()
    type_draft(draft)
    print("Stage role withdrawal",flush=True)
    role(False)
    try:
        time.sleep(2)
        # Android may terminate the launcher on permission loss.
        if LAUNCHER in adb("shell","dumpsys","activity","top").split("ACTIVITY ")[-1][:120]:
            screen("KIDS PHONE",forbidden=(private,visible,draft,"Text message"))
        open_messages()
        screen("Ask a parent to finish setup",forbidden=(private,visible,draft,"Text message"))
        access("withdrawn")
    finally:
        role(True)
    print("Stage contact request privacy",flush=True)
    fixture("ContactPrivacyTest","-e","syntheticInbox","yes")
    print("Stage parent review",flush=True)
    fixture("InboxFixture","-e","demoStep","parent")
    try:
        access("parent")
        open_messages()
        screen("PARENT MODE",visible,private)
        parent_draft="ParentDraft"+suffix
        type_draft(parent_draft)
        print("Stage parent session replacement with unsent draft",flush=True)
        fixture("InboxFixture","-e","demoStep","parent")
        time.sleep(2)
        screen("PARENT MODE","Phone",forbidden=(private,visible,parent_draft,"Text message"))
        open_messages()
        screen("PARENT MODE",private,forbidden=(parent_draft,))
        type_draft(parent_draft)
        print("Stage natural parent timeout in open inbox",flush=True)
        time.sleep(61)
        screen("KIDS PHONE","Phone",forbidden=(private,visible,parent_draft,"Text message"))
        open_messages()
        screen("KIDS PHONE",visible,forbidden=(private,parent_draft))
        type_draft(draft)
        adb("shell","am","start","-W","-a","android.intent.action.SENDTO",
            "-d","sms:","-n",LAUNCHER+"/.Home")
        screen("KIDS PHONE","Phone",forbidden=(private,visible,draft,"Text message"))
        open_messages()
        screen("KIDS PHONE",visible,forbidden=(draft,private,parent_draft))
        adb("shell","input","keyevent","KEYCODE_BACK")
    finally:
        fixture("InboxFixture","-e","demoStep","temporary")
    print("Stage temporary approval and offline expiry",flush=True)
    access("approved")
    temporary="Temporary"+suffix
    adb("emu","sms","send",second,temporary)
    open_messages()
    screen("KIDS PHONE",visible,temporary,forbidden=(private,))
    fixture("InboxFixture","-e","demoStep","endTemporary")
    time.sleep(2)
    screen("Messages",forbidden=(private,temporary))
    access("child")
    open_messages()
    screen("KIDS PHONE",visible,forbidden=(private,temporary))
    adb("shell","input","keyevent","KEYCODE_BACK")
    fixture("InboxFixture","-e","demoStep","approve")
    print("Stage new approval",flush=True)
    access("approved")
    adb("emu","sms","send",second,later)
    open_messages()
    screen("KIDS PHONE",visible,later,forbidden=(private,temporary))
    print("Stage receive-only with existing approved history",flush=True)
    type_draft(draft)
    fixture("InboxFixture","-e","demoStep","receive")
    time.sleep(2)
    screen("KIDS PHONE","Messages",forbidden=("Text message","Phone number","Send",private,temporary,draft))
    access("receive")
    readonly="ReadOnly"+suffix
    adb("emu","sms","send",first,readonly)
    open_messages()
    screen("KIDS PHONE","Read only",readonly,later,
           forbidden=("Text message","Phone number","Send","Reply",private,temporary,draft))
    print("Stage texting disabled with silent retention",flush=True)
    fixture("InboxFixture","-e","demoStep","off")
    time.sleep(2)
    history=(private,temporary,visible,later,readonly,draft)
    screen("KIDS PHONE","Contacts",forbidden=("Messages","Text message","Send",*history))
    access("off")
    retained="Retained"+suffix
    silent_delivery(first,retained)
    adb("shell","am","start","-W","-n",LAUNCHER+"/.Home")
    screen("KIDS PHONE","Contacts",forbidden=("Messages","Text message","Send",retained,*history))
    print("Stage cold start with texting disabled",flush=True)
    adb("shell","am","force-stop",LAUNCHER)
    adb("shell","am","start","-W","-n",LAUNCHER+"/.Home")
    screen("KIDS PHONE","Contacts",forbidden=("Messages","Text message","Send",retained,*history))
    print("Stage unrestricted parent review while texting disabled",flush=True)
    fixture("InboxFixture","-e","demoStep","parentOff")
    try:
        access("parentOff")
        open_messages()
        screen("PARENT MODE","Send",retained,forbidden=(draft,))
    finally:
        fixture("InboxFixture","-e","demoStep","resume")
    print("Stage restored texting with new approval periods",flush=True)
    time.sleep(2)
    screen("KIDS PHONE","Messages",forbidden=(retained,*history))
    access("resume")
    fresh="Fresh"+suffix
    adb("emu","sms","send",first,fresh)
    open_messages()
    screen("KIDS PHONE","Send",fresh,forbidden=(retained,*history))
    check_shared_contacts()
    check_send_permission()
    print("PASS recipient checks, role loss, texting modes, parent review, approval history and shared Contacts")


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port",type=int,choices=(5586,5588,5590),default=5588)
    parser.add_argument("--stage-sms",action="store_true",help="Exercise the opt-in staging SMS build")
    args=parser.parse_args()
    SERIAL=f"emulator-{args.port}"
    if args.stage_sms:
        AGENT="org.kidsphone.stage.agent"
        LAUNCHER="org.kidsphone.stage.launcher"
    main()
