"""Exercise artifact checks without bundling credentials or requiring an SDK."""
import io
from pathlib import Path
from zipfile import ZipFile

import pytest

from scripts import package_preview as pkg


def source(root):
    folder = root / pkg.COMPONENT
    folder.mkdir(parents=True)
    for name in pkg.FILES:
        path = folder / name
        path.parent.mkdir(exist_ok=True)
        path.write_bytes((pkg.ROOT / pkg.COMPONENT / name).read_bytes())
    return folder


def test_archive_is_deterministic_and_excludes_state(tmp_path):
    folder = source(tmp_path)
    version, blob = pkg.integration(tmp_path)
    (folder / "test.sqlite").write_bytes(b"private")
    (folder / "local.log").write_text("local")
    assert pkg.integration(tmp_path) == (version, blob)
    with ZipFile(io.BytesIO(blob)) as archive:
        assert archive.namelist() == sorted(pkg.FILES)
        assert archive.testzip() is None
    (folder / "unknown.py").write_text("")
    with pytest.raises(pkg.PackageError):
        pkg.integration(tmp_path)


def test_no_linked_or_private_files(tmp_path):
    folder = source(tmp_path)
    target = folder / "panel.js"
    target.write_text("example@" + "invalid.test")
    with pytest.raises(pkg.PackageError):
        pkg.integration(tmp_path)
    moved = tmp_path / "other"
    target.rename(moved)
    moved.write_text("")
    target.symlink_to(moved)
    with pytest.raises(pkg.PackageError):
        pkg.integration(tmp_path)


def test_pair_and_checksums(tmp_path, monkeypatch):
    source(tmp_path)
    for module in pkg.MODULES:
        debug = tmp_path / "android" / module / "build/outputs/apk/debug"
        debug.mkdir(parents=True)
        (debug / f"{module}-debug.apk").write_text(module)
    version, archive = pkg.integration(tmp_path)
    names = pkg.filenames(version)
    monkeypatch.setattr(pkg, "inspect_apk", lambda path, module, v, variant: (1, module))
    with pytest.raises(pkg.PackageError, match="mismatch"):
        pkg.package(tmp_path)
    monkeypatch.setattr(pkg, "inspect_apk", lambda path, module, v, variant: (1, "same"))
    bundle = pkg.package(tmp_path)
    assert pkg.package(tmp_path) == bundle
    (bundle / names["integration"]).write_bytes(b"changed")
    with pytest.raises(pkg.PackageError, match="Checksum"):
        pkg.verify(bundle, version, archive)
    (bundle / pkg.CHECKSUMS).write_bytes(pkg.sums(bundle, names.values()))
    with pytest.raises(pkg.PackageError, match="source"):
        pkg.verify(bundle, version, archive)


@pytest.mark.parametrize("error", ["wrong.package", "release", "wrong.version", "unsigned"])
def test_reject_invalid_apks(error, monkeypatch):
    def sdk(command, *args):
        if command == "apksigner":
            return "" if error == "unsigned" else "V2 Signer: certificate SHA-256 digest: " + "a"*64
        app = "org.example.other" if error == "wrong.package" else "org.kidsphone.agent"
        if "xmltree" in args:
            return 'E: application (line=1) "org.kidsphone.agent.Admin" "android.permission.BIND_DEVICE_ADMIN"'
        header = debug_badging(app, {"android.permission."+p for p in (
            "READ_PHONE_STATE","ACCESS_FINE_LOCATION","ACCESS_COARSE_LOCATION","ACCESS_BACKGROUND_LOCATION","REQUEST_INSTALL_PACKAGES")})
        if error=="release":
            return header.replace("application-debuggable","")
        return header.replace("1.0.0-dev","1.1.0-dev") if error=="wrong.version" else header
    monkeypatch.setattr(pkg, "sdk_tool", sdk)
    expected = {"unsigned":"valid APK signer", "wrong.version":"versions",
                "wrong.package":"app ID","release":"debug APK"}
    with pytest.raises(pkg.PackageError, match=expected[error]):
        pkg.inspect_apk(Path("agent.apk"), "agent", "1.0.0")


def debug_badging(app_id, requested):
    return (f"package: name='{app_id}' versionCode='1' versionName='1.0.0-dev'\napplication-debuggable\n"
            + "".join(f"uses-permission: name='{value}'\n" for value in
                      {"android.permission.HIDE_OVERLAY_WINDOWS", *requested}))


@pytest.mark.parametrize("variant", ["stage","pilot"])
@pytest.mark.parametrize("module", ["launcher","agent"])
def test_variant_identity_and_roles(monkeypatch, variant, module):
    app_id = f"org.kidsphone.{variant}.{module}"
    admin = f'"{app_id}.Admin" "android.permission.BIND_DEVICE_ADMIN"'
    home = '"android.intent.category.HOME"'
    role = admin if module=="agent" else home
    marker = role if variant=="pilot" else ""
    requested=set()
    if variant=="pilot":
        requested.update({"android.permission.ACCESS_COARSE_LOCATION","android.permission.ACCESS_FINE_LOCATION"})
        if module=="agent":
            requested.update({"android.permission.READ_PHONE_STATE","android.permission.ACCESS_BACKGROUND_LOCATION","android.permission.REQUEST_INSTALL_PACKAGES"})

    def sdk(command, *args):
        if command=="apksigner":
            return "V2 Signer: certificate SHA-256 digest: " + "a"*64
        if "xmltree" in args:
            return f"E: queries {home} E: application (line=1) {marker}"
        return debug_badging(app_id,requested)

    monkeypatch.setattr(pkg,"sdk_tool",sdk)
    path=Path("test.apk")
    assert pkg.inspect_apk(path,module,"1.0.0",variant)==(1,"a"*64)
    with pytest.raises(pkg.PackageError,match="ID"):
        pkg.inspect_apk(path,module,"1.0.0")
    marker = "" if variant=="pilot" else role
    with pytest.raises(pkg.PackageError,match="Home|admin"):
        pkg.inspect_apk(path,module,"1.0.0",variant)
    marker = role if variant=="pilot" else ""
    requested.add("android.permission.READ_SMS")
    with pytest.raises(pkg.PackageError,match="messaging"):
        pkg.inspect_apk(path,module,"1.0.0",variant)


def test_sms_requires_opt_in_and_complete_handlers(monkeypatch):
    app_id="org.kidsphone.stage.launcher"
    tokens=["android.intent.action.SENDTO","android.provider.Telephony.SMS_DELIVER",
            "android.provider.Telephony.WAP_PUSH_DELIVER","android.intent.action.RESPOND_VIA_MESSAGE"]
    tokens.extend("android.permission."+p for p in ("BROADCAST_SMS","BROADCAST_WAP_PUSH",
                  "SEND_RESPOND_VIA_MESSAGE","READ_SMS","SEND_SMS","RECEIVE_SMS"))

    def sdk(command,*args):
        if command=="apksigner":
            return "Signer #1 certificate SHA-256 digest: "+"a"*64
        if "xmltree" in args:
            return "E: application (line=1) "+" ".join(f'"{t}"' for t in manifest)
        return debug_badging(app_id,manifest)

    monkeypatch.setattr(pkg,"sdk_tool",sdk)
    args=(Path("test.apk"),"launcher","1.0.0")
    manifest=tokens
    assert pkg.inspect_apk(*args,"stage-sms")== (1,"a"*64)
    with pytest.raises(pkg.PackageError):
        pkg.inspect_apk(*args,"stage")
    for missing in tokens:
        manifest=[token for token in tokens if token!=missing]
        with pytest.raises(pkg.PackageError):
            pkg.inspect_apk(*args,"stage-sms")
    for extra in ("ACCESS_BACKGROUND_LOCATION","REQUEST_INSTALL_PACKAGES","RECEIVE_MMS"):
        manifest=tokens+["android.permission."+extra]
        with pytest.raises(pkg.PackageError):
            pkg.inspect_apk(*args,"stage-sms")


@pytest.mark.parametrize("module", ["agent","launcher"])
def test_preview_blocks_missing_protection_and_test_marker_access(monkeypatch, module):
    header = f"package: name='org.kidsphone.{module}' versionName='1.0.0-dev'\napplication-debuggable\n"
    monkeypatch.setattr(pkg, "sdk_tool", lambda *args: header)
    with pytest.raises(pkg.PackageError, match="Missing overlay protection"):
        pkg.inspect_apk(Path("test.apk"),module,"1.0.0")
    header += "uses-permission: name='android.permission.HIDE_OVERLAY_WINDOWS'\n"
    header += "uses-permission: name='android.permission.SYSTEM_ALERT_WINDOW'\n"
    with pytest.raises(pkg.PackageError, match="Unexpected overlay access"):
        pkg.inspect_apk(Path("test.apk"),module,"1.0.0")


@pytest.mark.parametrize("module", ["agent", "launcher"])
def test_standard_roles_and_permissions_are_module_specific(monkeypatch, module):
    admin = {"org.kidsphone.agent.Admin", "android.permission.BIND_DEVICE_ADMIN"}
    home = {"android.intent.category.HOME"}
    handlers = {"android.intent.action.SENDTO", "android.provider.Telephony.SMS_DELIVER",
                "android.provider.Telephony.WAP_PUSH_DELIVER", "android.intent.action.RESPOND_VIA_MESSAGE",
                "android.permission.BROADCAST_SMS", "android.permission.BROADCAST_WAP_PUSH",
                "android.permission.SEND_RESPOND_VIA_MESSAGE"}
    sms = {"android.permission."+p for p in ("READ_SMS","SEND_SMS","RECEIVE_SMS")}
    agent_only = {"android.permission.READ_PHONE_STATE","android.permission.REQUEST_INSTALL_PACKAGES","android.permission.ACCESS_BACKGROUND_LOCATION"}
    location = {"android.permission.ACCESS_COARSE_LOCATION","android.permission.ACCESS_FINE_LOCATION"}
    required = location | (admin | agent_only if module=="agent" else home | handlers | sms)
    forbidden = (admin | home | handlers | sms | agent_only) - required
    forbidden.update({"android.permission."+p for p in ("CALL_PHONE","ANSWER_PHONE_CALLS","READ_CALL_LOG","WRITE_CALL_LOG","READ_PHONE_NUMBERS")})
    forbidden.update({"android.permission.RECEIVE_MMS","android.permission.RECEIVE_WAP_PUSH"})

    def sdk(command, *args):
        if command=="apksigner":
            return "Signer #1 certificate SHA-256 digest: "+"a"*64
        if "xmltree" in args:
            queries = 'E: queries "android.intent.category.HOME" "android.intent.action.SENDTO" '
            return queries+"E: application (line=1) "+" ".join(f'"{value}"' for value in manifest)
        return debug_badging(f"org.kidsphone.{module}",manifest)

    monkeypatch.setattr(pkg,"sdk_tool",sdk)
    args = (Path("test.apk"),module,"1.0.0")
    manifest = required
    assert pkg.inspect_apk(*args)==(1,"a"*64)
    for marker in required | forbidden:
        manifest = required ^ {marker}
        with pytest.raises(pkg.PackageError):
            pkg.inspect_apk(*args)
