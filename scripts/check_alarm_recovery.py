"""Observe a scheduled lock-task cutoff after agent process death on a fresh KidsPair emulator."""
import argparse
import re
import subprocess
import time

SERIAL = "emulator-5586"
AGENT = "org.kidsphone.agent"
HOME = "org.kidsphone.launcher/.Home"
APP = "org.example.kidsfixture/android.app.Activity"


def require(condition, reason):
    if not condition:
        raise RuntimeError(reason)


def adb(*args):
    result = subprocess.run(["adb", "-s", SERIAL, *args], capture_output=True, timeout=60)
    require(result.returncode == 0, "Disposable emulator operation failed")
    return result.stdout.decode(errors="replace").strip()


def phase(name, grant_seconds=50):
    output = adb("shell", "am", "instrument", "-w", "-e", "class", AGENT + ".AlarmRecoveryTest",
                 "-e", "timerPhase", name, "-e", "grantSeconds", str(grant_seconds), AGENT + ".test/androidx.test.runner.AndroidJUnitRunner")
    require("OK (1 test)" in output, "Timer fixture failed at " + name)


def elapsed():
    return int(float(adb("shell", "cat", "/proc/uptime").split()[0]) * 1000)


def foreground(component, seconds, starting=False, parent=False):
    mode = "mLockTaskModeState=" + ("NONE" if parent else "LOCKED")
    until = time.monotonic() + seconds
    while time.monotonic() < until:
        tasks = adb("shell", "dumpsys", "activity", "activities")
        if starting and mode not in tasks:
            time.sleep(.2)
            continue
        require(mode in tasks, "Unexpected lock task state during observation")
        if any("ResumedActivity" in line and component in line for line in tasks.splitlines()):
            return
        time.sleep(.2)
    raise RuntimeError("Expected foreground task was not observed")


def terminate_debug_process(package, deadline):
    for _ in range(30):
        rows = adb("shell", "ps", "-A", "-o", "PID,NAME").splitlines()
        if any(row.split()[-1:] == [package] for row in rows):
            break
        time.sleep(.1)
    pid = adb("shell", "pidof", package)
    require(re.fullmatch("[1-9][0-9]*", pid), "Expected a single agent process")
    require(adb("shell", "run-as", package, "cat", "/proc/" + pid + "/cmdline").split("\0")[0] == package,
            "Unexpected process name")
    require(deadline - elapsed() > 10000, "Not enough time to observe agent exit")
    # Same-UID signal on a disposable debug install. A force-stop would cancel alarms.
    adb("shell", "run-as", package, "kill", "-s", "KILL", pid)
    return pid


def reboot_check():
    before = adb("shell", "cat", "/proc/sys/kernel/random/boot_id")
    require(bool(before), "Expected original boot identifier")
    adb("reboot")
    for _ in range(100):
        time.sleep(2)
        try:
            if adb("shell", "getprop", "sys.boot_completed") == "1" and (
                    adb("shell", "cat", "/proc/sys/kernel/random/boot_id") != before):
                break
        except RuntimeError:
            continue
    else:
        raise RuntimeError("Emulator restart was not confirmed")
    require(adb("emu", "avd", "name").splitlines()[0] == "KidsPair", "Unexpected emulator")
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    foreground(HOME, 25, starting=True)
    tasks = adb("shell", "dumpsys", "activity", "activities")
    require(re.search(r"#0 Task[^\n]*org[.]kidsphone[.]launcher[.]kiosk", tasks),
            "Missing locked fallback task after reboot")
    for _ in range(90):
        tasks = adb("shell", "dumpsys", "activity", "activities")
        require("mLockTaskModeState=LOCKED" in tasks, "Lock lost after start")
        if "org.example.kidsfixture" not in tasks.partition("mLockTaskPackages")[2]:
            break
        time.sleep(1)
    phase("verify")
    print("PASS reboot, locked fallback, local cutoff, dialer and parent release")


def pending(action, suffix):
    tag = re.escape(AGENT + "." + action + suffix)
    return re.search(r"tag=\S*" + tag + r"\s+type=", adb("shell", "dumpsys", "alarm"))


def permission(mode):
    adb("shell", "appops", "set", AGENT, "SCHEDULE_EXACT_ALARM", mode)


def revoke_exact(action):
    require(pending(action, "") and pending(action, ".FALLBACK") and pending(action, ".RECHECK"), "Expected independent alarms")
    permission("deny")
    for _ in range(30):
        if not pending(action, ""):
            break
        time.sleep(.2)
    require(not pending(action, "") and pending(action, ".FALLBACK"), "Expected only fallback after revocation")
    require(AGENT not in adb("shell", "ps", "-A", "-o", "NAME").splitlines(),
            "Agent survived revocation")


def sleep_through_cutoff(deadline, revoke_action=None, overlap=False, late_revoke=False):
    second = "org.example.secondfixture"

    def suspended():
        info = adb("shell", "dumpsys", "package", APP.partition("/")[0])
        row = re.search(r"(?m)^ +User 0:.*?\bsuspended=(true|false)\b", info)
        require(row is not None, "Unable to verify fixture suspension")
        return row.group(1) == "true"

    def permitted(package=APP.partition("/")[0]):
        tasks = adb("shell", "dumpsys", "activity", "activities")
        require("mLockTaskModeState=LOCKED" in tasks, "Kiosk lock lost")
        packages = tasks.partition("mLockTaskPackages")[2].partition("\n\n")[0]
        require(HOME.partition("/")[0] in packages, "Missing locked Home allowlist")
        return package in packages

    try:
        adb("shell", "dumpsys", "battery", "unplug")
        adb("shell", "input", "keyevent", "KEYCODE_SLEEP")
        adb("shell", "cmd", "deviceidle", "force-idle")
        require(adb("shell", "cmd", "deviceidle", "get", "deep") == "IDLE", "Idle mode unavailable")
        require(permitted() and not suspended(), "App unavailable before idle cutoff")
        if revoke_action:
            if late_revoke:
                time.sleep(max(0, (deadline - elapsed() - 15000) / 1000))
                require(12000 <= deadline - elapsed() <= 15500, "Missed late revocation window")
                require(adb("shell", "cmd", "deviceidle", "get", "deep") == "IDLE", "Idle ended before revocation")
                require(permitted(), "Grant withdrawn before revocation")
            require(AGENT in adb("shell", "ps", "-A", "-o", "NAME").splitlines(),
                    "Agent exited before permission loss")
            revoke_exact(revoke_action)
            require(deadline - elapsed() > 10000, "Revocation too close to deadline")
            print("PASS revoked in idle, Agent exited and fallback survived", flush=True)
        first = deadline - 20000 if overlap else deadline
        time.sleep(max(0, (first - elapsed() - 3000) / 1000))
        if not revoke_action:
            require(permitted(), "App withdrawn early")
            processes = adb("shell", "ps", "-A", "-o", "NAME").splitlines()
            require(AGENT not in processes and "org.kidsphone.launcher" not in processes,
                    "Agent or Launcher restarted before cutoff")
        if overlap:
            require(permitted(second), "Temporary app missing before its deadline")
            while permitted(second):
                require(elapsed() < first + 8000, "First approval survived its cutoff")
                require(permitted(), "Schedule exception ended with app approval")
                time.sleep(.25)
            delta = elapsed() - first
            require(-100 <= delta <= 8500 and permitted(), "Unexpected first cutoff")
            print("PASS temporary app withdrawn independently, delay in ms", delta, flush=True)
            time.sleep(max(0, (deadline - elapsed() - 3000) / 1000))
            require(permitted() and not permitted(second), "Incorrect permissions between deadlines")
        while permitted():
            now = elapsed()
            if revoke_action and now >= deadline + 8000:
                print("LATE fixture still allowed eight seconds after idle cutoff", flush=True)
                break
            require(now < deadline + 8000, "App remained allowed after idle cutoff")
            time.sleep(.25)
        delta = elapsed() - deadline
        late = permitted()
        if overlap:
            require(not permitted(second), "First approval returned at second deadline")
        if not late:
            require((revoke_action or delta >= -100) and delta <= 8500, "Unexpected idle withdrawal time")
            # Lock-task removal and Android package suspension are separate calls.
            while not suspended():
                require(elapsed() < deadline + 8000, "Fixture left unsuspended in idle")
                time.sleep(.1)
            print("PASS Android package suspended before wake", flush=True)
        require("mWakefulness=Asleep" in adb("shell", "dumpsys", "power"), "Screen awake during cutoff")
        require(adb("shell", "cmd", "deviceidle", "get", "deep") == "IDLE", "Idle ended before cutoff")
        if not late:
            print("PASS app withdrawn while asleep, observed delay in ms", delta)
    finally:
        wake = elapsed()
        adb("shell", "cmd", "deviceidle", "unforce")
        adb("shell", "dumpsys", "battery", "reset")
        adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        adb("shell", "wm", "dismiss-keyguard")
    foreground(HOME, 10)
    if revoke_action:
        require(not permitted(), "App still allowed after waking")
        print("Locked Home and app withdrawn after leaving idle, ms", elapsed() - wake, flush=True)
        phase("grantDenied")
        permission("allow")
    phase("verify")
    require(not suspended(), "Fixture still suspended after kiosk release")
    print("PASS locked Home, dialer retention and fixture release")
    require(not late, "Recovered only after leaving idle")


def check_revocation(action, target, deadline, parent):
    try:
        revoke_exact(action)
        foreground(target, 3, parent=parent)
        require(deadline - elapsed() > 10000, "Revocation too close to deadline")
        print("PASS exact alarm removed, Agent absent, fallback pending", flush=True)
        if action == "GRANT_END":
            foreground(HOME, (deadline - elapsed()) / 1000)
            require(elapsed() < deadline, "Grant not withdrawn early after permission loss")
            print("PASS grant closed early on permission loss, remaining ms", deadline - elapsed(), flush=True)
            phase("grantDenied")
        else:
            observe_restart(target, deadline, parent)
    finally:
        permission("allow")
    phase("verify")
    require(not any(pending(action, suffix) for suffix in ("", ".FALLBACK", ".RECHECK")),
            "Alarm retained after release")


def observe_restart(target, deadline, parent):
    recovered = False
    while elapsed() < deadline - 2000:
        processes = adb("shell", "ps", "-A", "-o", "NAME").splitlines()
        require("org.kidsphone.launcher" not in processes, "Unexpected Launcher restart")
        if AGENT in processes and not recovered:
            recovered = True
            print("Agent restarted before deadline, remaining ms", deadline - elapsed(), flush=True)
        foreground(target, 2, parent=parent)
        time.sleep(.5)
    foreground(HOME, (deadline - elapsed()) / 1000 + 10, starting=parent)
    require(recovered, "No early recovery observed")
    delta = elapsed() - deadline
    require(delta >= -100, "Early withdrawal")
    print("PASS locked Home after revocation, observed delay in ms", delta, flush=True)


def main(both, parent, exit_test, reboot, period=False, revoke=False, grant=None, grant_seconds=50, bedtime=False):
    require(adb("emu", "avd", "name").splitlines()[0] == "KidsPair", "Use a disposable KidsPair AVD")
    require(adb("shell", "getprop", "ro.kernel.qemu") == "1", "Expected emulator")
    require([s.strip() for s in adb("shell", "dumpsys", "account").splitlines()
             if s.strip().startswith("Accounts:")] == ["Accounts: 0"], "Expected empty emulator")
    require(AGENT + "/.Admin" in adb("shell", "dpm", "list-owners"), "Expected test owner")
    if exit_test:
        adb("shell", "am", "start", "-W", "-a", "android.settings.SETTINGS")
        foreground("com.android.settings/", 6, parent=True)
    phase(grant or ("period" if period else "parent" if parent else "arm"), grant_seconds)
    deadline = int(adb("shell", "run-as", AGENT, "cat", "files/timer-deadline"))
    if parent:
        adb("shell", "am", "start", "-n", HOME)
    foreground(HOME, 10, starting=True, parent=parent)
    if reboot:
        reboot_check()
        return
    action = "PERIOD_CHANGE" if period or bedtime else "END_SESSION" if parent else "CHECK_BUDGET"
    if grant:
        action = "GRANT_END"
    # The fixture registers the alarm before it exits. Home can be resumed
    # before its first provider read, so observe the agent before leaving Home.
    for _ in range(40):
        alarms = adb("shell", "dumpsys", "alarm")
        if re.search(r"tag=.*org[.]kidsphone[.]agent[.]" + action + r"\s+type=.*window=0\b", alarms):
            rows = adb("shell", "ps", "-A", "-o", "PID,NAME").splitlines()
            agents = [row.split()[0] for row in rows if row.split()[-1:] == [AGENT]]
            if agents:
                require(len(agents) == 1 and re.fullmatch("[1-9][0-9]*", agents[0]),
                        "Expected a single agent process")
                pid = agents[0]
                break
        time.sleep(.25)
    else:
        raise RuntimeError("Did not observe both an exact alarm and a running agent on Home")
    if exit_test:
        start = elapsed()
        pid = terminate_debug_process("org.kidsphone.launcher", deadline)
        gap = False
        settings = False
        while elapsed() - start < 6000:
            tasks = adb("shell", "dumpsys", "activity", "activities")
            locked = "mLockTaskModeState=LOCKED" in tasks
            gap |= not locked
            resumed = [line for line in tasks.splitlines() if "ResumedActivity" in line]
            settings |= any("com.android.settings/" in line for line in resumed)
            if locked and any(HOME in line for line in resumed):
                rows = adb("shell", "ps", "-A", "-o", "PID,NAME").splitlines()
                if any(row.split()[-1:] == ["org.kidsphone.launcher"] and row.split()[0] != pid for row in rows):
                    break
        else:
            raise RuntimeError("Launcher death did not recover within six seconds")
        print("Recovery ms", elapsed()-start, "lock gap sampled", gap, "Settings sampled", settings)
        require(not gap and not settings, "Lock gap or Settings observed after Home died")
        phase("recovered")
        print("PASS locked fallback returned to Home without a sampled gap")
        return
    if parent:
        adb("shell", "am", "start", "-a", "android.settings.SETTINGS")
    else:
        adb("shell", "am", "start", "-n", APP)
    target = "com.android.settings/" if parent else APP
    foreground(target, 8, parent=parent)
    if revoke:
        # Prevent background policy reads from restarting the Agent and
        # re-arming an in-process timer before the fallback is delivered.
        terminate_debug_process("org.kidsphone.launcher", deadline)
        foreground(target, 3, parent=parent)
        if revoke in ("idle","late"):
            try:
                sleep_through_cutoff(deadline, action, late_revoke=revoke=="late")
            finally:
                permission("allow")
        else:
            check_revocation(action, target, deadline, parent)
        return
    if both:
        terminate_debug_process("org.kidsphone.launcher", deadline)
        time.sleep(1)
        foreground(target, 2, parent=parent)
    if AGENT in adb("shell", "ps", "-A", "-o", "NAME").splitlines():
        pid = terminate_debug_process(AGENT, deadline)
    time.sleep(1)
    processes = adb("shell", "ps", "-A", "-o", "PID,NAME").splitlines()
    require(not any(row.split() == [pid, AGENT] for row in processes), "Original agent still running")
    early = any(row.split()[-1:] == [AGENT] for row in processes)
    print("Replacement agent observed after one second:", early, flush=True)
    foreground(target, 2, parent=parent)
    print("PASS agent exited with expected foreground task and lock state", flush=True)
    if period or grant or bedtime:
        require(not early, "Agent already running after exit")
        sleep_through_cutoff(deadline, overlap=grant=="overlap")
        return
    if both:
        require(not early, "Agent already running after exit")
        while elapsed() < deadline - 2000:
            processes = adb("shell", "ps", "-A", "-o", "NAME").splitlines()
            require((parent or AGENT not in processes) and "org.kidsphone.launcher" not in processes,
                    "Unexpected process restart before the alarm window")
            foreground(target, 2, parent=parent)
            time.sleep(.5)
        print("PASS pre-deadline foreground and process checks", flush=True)
    foreground(HOME, max(1, (deadline - elapsed()) / 1000 + 6), starting=parent)
    delta = elapsed() - deadline
    require(-100 <= delta <= 6000, "Unexpected cutoff time")
    require(adb("shell", "pidof", AGENT) != pid, "Expected a new agent process")
    print("Locked Home observed within", delta, "ms of the deadline", flush=True)
    phase("verify")
    print("PASS cutoff, dialer retention and fixture release")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--both", action="store_true", help="Also terminate the background test launcher")
    parser.add_argument("--parent", action="store_true", help="Check return from Android Settings at parent expiry")
    parser.add_argument("--exit-test", action="store_true", help="Terminate the child Home process above the locked fallback")
    parser.add_argument("--reboot", action="store_true", help="Restart the disposable owner emulator")
    parser.add_argument("--idle-bedtime", action="store_true", help="Check ordinary closing time in forced idle after both processes exit")
    parser.add_argument("--idle-period", action="store_true", help="Check a shared period in forced idle after both processes exit")
    parser.add_argument("--revoke", choices=("parent", "period", "app", "schedule"),
                        help="Revoke exact alarms with Settings or the test app open on an awake emulator")
    parser.add_argument("--idle-grant", choices=("app","schedule","overlap"),
                        help="Stop both processes and sleep through a temporary grant")
    parser.add_argument("--idle-revoke", choices=("app", "schedule"),
                        help="Revoke exact alarms after the managed emulator enters deep idle")
    parser.add_argument("--port", type=int, choices=(5586,5590,5594), default=5586)
    parser.add_argument("--grant-seconds", type=int, default=50,
                        help="Duration for single idle app or schedule grants (30 to 3600 seconds)")
    parser.add_argument("--late-revoke", action="store_true",
                        help="With --idle-revoke, withdraw permission 15 seconds before expiry")
    args = parser.parse_args()
    if args.late_revoke and not args.idle_revoke:
        parser.error("Use --late-revoke only with --idle-revoke")
    if args.grant_seconds != 50 and (not 30 <= args.grant_seconds <= 3600 or
                                   (args.idle_grant or args.idle_revoke) not in ("app", "schedule")):
        parser.error("Use 30 to 3600 seconds with a single idle grant or idle revocation")
    SERIAL = f"emulator-{args.port}"
    if args.idle_bedtime:
        if any((args.parent,args.both,args.idle_period,args.reboot,args.exit_test,args.revoke,args.idle_grant,args.idle_revoke)):
            parser.error("Use --idle-bedtime alone")
        main(True, False, False, False, bedtime=True)
        raise SystemExit(0)
    if args.idle_revoke:
        if args.parent or args.both or args.idle_period or args.reboot or args.exit_test or args.revoke or args.idle_grant:
            parser.error("Use --idle-revoke alone")
        main(False, False, False, False, revoke="late" if args.late_revoke else "idle", grant=args.idle_revoke, grant_seconds=args.grant_seconds)
        raise SystemExit(0)
    if args.idle_grant:
        if args.parent or args.both or args.idle_period or args.reboot or args.exit_test or args.revoke:
            parser.error("Use --idle-grant alone")
        if args.idle_grant=="overlap":
            require(adb("shell", "pm", "path", "org.example.secondfixture").startswith("package:"),
                    "Install the second disposable fixture before testing overlapping grants")
        main(True, False, False, False, grant=args.idle_grant, grant_seconds=args.grant_seconds)
        raise SystemExit(0)
    if args.revoke:
        if args.parent or args.both or args.idle_period or args.reboot or args.exit_test:
            parser.error("Use --revoke alone")
        grant = args.revoke if args.revoke in ("app", "schedule") else None
        main(False, args.revoke == "parent", False, False, args.revoke == "period", True, grant)
        raise SystemExit(0)
    if args.idle_period and (args.both or args.parent or args.exit_test or args.reboot):
        parser.error("Use --idle-period alone")
    if args.reboot and (args.exit_test or args.parent or args.both):
        parser.error("Use --reboot alone")
    if args.exit_test and (args.parent or args.both):
        parser.error("Use --exit-test alone")
    main(args.both or args.idle_period, args.parent, args.exit_test, args.reboot, args.idle_period)
