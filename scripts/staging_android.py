"""Generate disposable Android sources with isolated IDs and no default app eligibility."""
from pathlib import Path
import subprocess
import sys
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[1]
dest = Path(sys.argv[1]).resolve()
dest.mkdir(mode=0o700,parents=True,exist_ok=False)
for relative in subprocess.check_output(["git","ls-files","android"],cwd=root,text=True).splitlines():
    if not relative.endswith((".java",".kt",".kts",".properties",".xml")):
        continue
    out = dest/Path(relative).relative_to("android")
    out.parent.mkdir(parents=True,exist_ok=True)
    content = (root/relative).read_text().replace("org.kidsphone","org.kidsphone.stage")
    content = content.replace('startsWith("org.kidsphone.stage.")','startsWith("org.kidsphone.")')
    if relative.endswith("/src/main/AndroidManifest.xml"):
        ns = "http://schemas.android.com/apk/res/android"
        ET.register_namespace("android",ns)
        manifest = ET.fromstring(content)
        app = manifest.find("application")
        attr = "{"+ns+"}name"
        app.set("{"+ns+"}label","Kids Phone Staging"+(" Agent" if "/agent/" in relative else ""))
        for node in list(app):
            if node.get(attr) in (".Admin",".Inbox",".Media",".Reply"):
                app.remove(node)
            elif node.get(attr)==".Home":
                for flow in node.findall("intent-filter"):
                    if not any(cat.get(attr)=="android.intent.category.LAUNCHER" for cat in flow.findall("category")):
                        node.remove(flow)
        for node in manifest.findall("uses-permission"):
            if node.get(attr,"").split(".")[-1] in {
                    "REQUEST_INSTALL_PACKAGES","READ_SMS","SEND_SMS","RECEIVE_SMS","RECEIVE_MMS",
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
