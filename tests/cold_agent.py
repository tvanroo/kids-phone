"""Build a throwaway Agent for OS-initiated sync after instrumentation exits."""
from pathlib import Path
import shutil
import subprocess


def fixture_build(folder, gradle, ca):
    # The OS starts a fresh process without the instrumentation TLS context.
    # Copy tracked sources only. No private key, system trust or release changes.
    root = Path(folder) / "android"
    for item in subprocess.check_output(["git", "ls-files", "android"], text=True).splitlines():
        destination = Path(folder) / item
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(item, destination)
    debug = root / "agent/src/debug"
    for kind in ("raw", "xml"):
        (debug / "res" / kind).mkdir(parents=True, exist_ok=True)
    (debug / "AndroidManifest.xml").write_text("""
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
  <application android:networkSecurityConfig="@xml/fixture_network"/>
</manifest>""")
    (debug / "res/raw/fixture_ca.pem").write_bytes(ca.cert_pem.bytes())
    (debug / "res/xml/fixture_network.xml").write_text("""
<network-security-config>
  <domain-config cleartextTrafficPermitted="false">
    <domain>127.0.0.1</domain>
    <trust-anchors><certificates src="@raw/fixture_ca"/></trust-anchors>
  </domain-config>
</network-security-config>""")
    subprocess.run([gradle, "--offline", "--max-workers=3", "-p", str(root),
                    ":agent:assembleDebug", ":agent:assembleDebugAndroidTest"],
                   check=True, stdout=subprocess.DEVNULL)
    output = root / "agent/build/outputs/apk"
    return (output / "debug/agent-debug.apk", output / "androidTest/debug/agent-debug-androidTest.apk")
