"""Keep managed pilot privileges out of the ordinary, side-by-side build."""
from pathlib import Path
import subprocess
import sys
import xml.etree.ElementTree as ET

import pytest


@pytest.mark.parametrize("managed,sms", [(False,False),(True,False),(False,True)])
def test_generated_roles(tmp_path, managed, sms):
    root = Path(__file__).resolve().parents[1]
    dest = tmp_path/"generated"
    command = [sys.executable, root/"scripts/staging_android.py", dest]
    if managed:
        command.append("--managed")
    if sms:
        command.append("--sms")
    subprocess.run(command, check=True)
    name = "{http://schemas.android.com/apk/res/android}name"
    namespace = "org.kidsphone.pilot" if managed else "org.kidsphone.stage"
    for module in ("agent","launcher"):
        path = dest/module
        assert f'applicationId = "{namespace}.{module}"' in (path/"build.gradle.kts").read_text()
        tree = ET.parse(path/"src/main/AndroidManifest.xml")
        permissions = {p.get(name) for p in tree.findall("uses-permission")}
        enabled=sms and module=="launcher"
        expected={"android.permission."+p for p in ("READ_SMS","SEND_SMS","RECEIVE_SMS")}
        assert {p for p in permissions if p.endswith(("_SMS","_MMS","_WAP_PUSH"))}==(expected if enabled else set())
        if not managed:
            assert not any(p.endswith(("_LOCATION","REQUEST_INSTALL_PACKAGES")) for p in permissions)
        components = {node.get(name) for node in tree.findall("./application/*")}
        handlers={".Inbox",".Reply",".Media"}
        assert components.intersection(handlers)==(handlers if enabled else set())
        assert ("android.permission.READ_PHONE_STATE" in permissions)==(module=="agent" and managed)
        assert (".RingingReceiver" in components)==(module=="agent" and managed)
        if module=="agent":
            assert (".Admin" in components)==managed
            assert ("android.permission.REQUEST_INSTALL_PACKAGES" in permissions)==managed
            assert ("android.permission.ACCESS_BACKGROUND_LOCATION" in permissions)==managed
        else:
            categories = {item.get(name) for item in tree.findall(".//activity/intent-filter/category")}
            assert ("android.intent.category.HOME" in categories)==managed
            assert "android.intent.category.LAUNCHER" in categories
            assert enabled==any(item.get(name)=="android.intent.action.SENDTO"
                           for item in tree.findall(".//activity/intent-filter/action"))


def test_sms_cannot_be_combined_with_managed_pilot(tmp_path):
    script=Path(__file__).resolve().parents[1]/"scripts/staging_android.py"
    dest=tmp_path/"generated"
    result=subprocess.run([sys.executable,script,"--managed","--sms",dest],capture_output=True)
    assert result.returncode==2 and not dest.exists()
