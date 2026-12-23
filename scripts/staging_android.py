"""Generate isolated ordinary staging or opt-in managed pilot Android sources."""
import argparse
from pathlib import Path
import subprocess
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("destination", type=Path)
modes = parser.add_mutually_exclusive_group()
modes.add_argument("--sms", action="store_true",
                   help="Enable SMS role eligibility on the ordinary staging launcher only.")
modes.add_argument("--managed", action="store_true",
                    help="Generate separate pilot packages eligible for Device Owner and Home on disposable devices.")
args = parser.parse_args()
namespace = "org.kidsphone.pilot" if args.managed else "org.kidsphone.stage"
label = "Kids Phone Pilot" if args.managed else "Kids Phone Staging"
dest = args.destination.resolve()
dest.mkdir(mode=0o700,parents=True,exist_ok=False)
for relative in subprocess.check_output(["git","ls-files","android"],cwd=root,text=True).splitlines():
    if not relative.endswith((".java",".kt",".kts",".properties",".xml")):
        continue
    out = dest/Path(relative).relative_to("android")
    out.parent.mkdir(parents=True,exist_ok=True)
    content = (root/relative).read_text().replace("org.kidsphone",namespace)
    content = content.replace(f'startsWith("{namespace}.")','startsWith("org.kidsphone.")')
    if relative.endswith("/src/main/AndroidManifest.xml"):
        ns = "http://schemas.android.com/apk/res/android"
        ET.register_namespace("android",ns)
        manifest = ET.fromstring(content)
        app = manifest.find("application")
        attr = "{"+ns+"}name"
        sms = args.sms and "/launcher/" in relative
        app.set("{"+ns+"}label",label+(" Agent" if "/agent/" in relative else " SMS" if sms else ""))
        for node in list(app):
            if sms and node.get(attr) in (".Inbox",".Media",".Reply"):
                continue
            if node.get(attr) in (".Admin",".RingingReceiver") and args.managed:
                continue
            if node.get(attr) in (".Admin",".RingingReceiver",".Inbox",".Media",".Reply"):
                app.remove(node)
            elif node.get(attr)==".Home":
                for flow in node.findall("intent-filter"):
                    if sms and any(action.get(attr)=="android.intent.action.SENDTO" for action in flow.findall("action")):
                        continue
                    allowed={"android.intent.category.LAUNCHER"}
                    if args.managed:
                        allowed.add("android.intent.category.HOME")
                    if not any(cat.get(attr) in allowed for cat in flow.findall("category")):
                        node.remove(flow)
        for node in manifest.findall("uses-permission"):
            if sms and node.get(attr) in {"android.permission."+p for p in ("READ_SMS","SEND_SMS","RECEIVE_SMS")}:
                continue
            if args.managed and node.get(attr,"").split(".")[-1] in {
                    "READ_PHONE_STATE","REQUEST_INSTALL_PACKAGES","ACCESS_COARSE_LOCATION","ACCESS_FINE_LOCATION","ACCESS_BACKGROUND_LOCATION"}:
                continue
            if node.get(attr,"").split(".")[-1] in {
                    "READ_PHONE_STATE","REQUEST_INSTALL_PACKAGES","READ_SMS","SEND_SMS","RECEIVE_SMS","RECEIVE_MMS",
                    "RECEIVE_WAP_PUSH","ACCESS_COARSE_LOCATION","ACCESS_FINE_LOCATION","ACCESS_BACKGROUND_LOCATION"}:
                manifest.remove(node)
        content=ET.tostring(manifest,encoding="unicode")
    if relative.endswith("/Main.kt"):
        content=content.replace("Scan Home Assistant QR","Scan staging QR")
        content=content.replace("In Home Assistant, open Kids Phone, choose the child and tap Pair phone.",
                                "In the staging console, choose the child and tap Pair test phone.")
        content=content.replace("in Home Assistant and select Confirm phone.", "in the staging console and select Confirm phone.")
        content=content.replace("Waiting for Home Assistant…","Waiting for the staging console…")
    out.write_text(content)
