"""Run only on the isolated KidsPair emulator with both instrumentation APKs."""
import argparse
import re
import socketserver
import subprocess
import threading
import time


class Loopback(socketserver.TCPServer):
    allow_reuse_address = True
    connections = 0


class DatagramMarker(socketserver.BaseRequestHandler):
    def handle(self):
        data, sock = self.request
        self.server.packets.append(data)
        if data in (b"A", b"B"):
            sock.sendto(b"K", self.client_address)


class Marker(socketserver.BaseRequestHandler):
    def handle(self):
        self.server.connections += 1
        self.request.sendall(b"K")


def adb(*args, timeout=10):
    return subprocess.check_output(["adb", "-s", SERIAL, *args],
                                   timeout=timeout, text=True)


def instrument(phase):
    result = adb("shell", "am", "instrument", "-w", "-r", "-e", "class",
                 "org.kidsphone.agent.OutageTest", "-e", "outage", "disposable",
                 "-e", "outagePhase", phase,
                 "org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner",
                 timeout=225 if phase=="managed" else 150)
    if "OK (1 test)" not in result:
        frame = re.search(r"OutageTest[.]kt:([0-9]{1,4})[)]", result)
        location = f" at OutageTest.kt line {frame[1]}" if frame else ""
        raise SystemExit(f"Outage {phase} failed{location}. Discard the disposable emulator.")

    if phase == "managed":
        for name in ("suspendMs", "restoreMs"):
            observed = re.findall(rf"^INSTRUMENTATION_STATUS: {name}=([0-9]+)\s*$", result, re.M)
            if len(observed) != 1 or int(observed[0]) > 12000:
                raise SystemExit(f"Missing or late managed VPN observation {name}")
            print(name, int(observed[0]))
        samples = re.findall(r"^INSTRUMENTATION_STATUS: lockSamples=([0-9]+)\s*$", result, re.M)
        if len(samples) != 1 or int(samples[0]) < 10:
            raise SystemExit("Missing lock task observations")
        print("PASS active app returned to locked Home, lock and dialer samples", int(samples[0]))


def check_target():
    if adb("shell", "getprop", "ro.kernel.qemu").strip() != "1":
        raise SystemExit("Expected an Android emulator")
    if adb("emu", "avd", "name").splitlines()[0] != "KidsPair":
        raise SystemExit("Expected disposable KidsPair emulator")
    accounts = adb("shell", "dumpsys", "account").splitlines()
    if [line.strip() for line in accounts if line.strip().startswith("Accounts:")] != ["Accounts: 0"]:
        raise SystemExit("Expected no accounts")


def main(reboot, tunnel, managed=False):
    tunnel = tunnel or managed
    check_target()
    address = ("127.0.0.1", 18468)
    with Loopback(address, Marker) as server, socketserver.UDPServer(address, DatagramMarker) as udp:
        udp.packets = []
        threading.Thread(target=udp.serve_forever, daemon=True).start()
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            if reboot:
                before = adb("shell", "cat", "/proc/sys/kernel/random/boot_id").strip()
                instrument("prepare")
                check_target()
                if not before or adb("shell", "cat", "/proc/sys/kernel/random/boot_id").strip() != before:
                    raise SystemExit("Test emulator changed before reboot")
                adb("reboot")
                time.sleep(4)
                for _ in range(90):
                    adb("wait-for-device", timeout=90)
                    if (adb("shell", "getprop", "sys.boot_completed").strip() == "1"
                            and adb("shell", "cat", "/proc/sys/kernel/random/boot_id").strip() != before):
                        break
                    time.sleep(1)
                else:
                    raise SystemExit("Emulator did not complete a fresh boot")
                check_target()
                instrument("resume")
            else:
                instrument("managed" if managed else "tunnel" if tunnel else "single")
        finally:
            server.shutdown()
            udp.shutdown()
        # Only Agent probes may reach the host while lockdown is active.
        protected = 3 + int(reboot) + 4 * int(tunnel)
        if server.connections != 4 + protected:
            raise SystemExit("Unexpected connection count at the local endpoint")
        if udp.packets != [b"A", b"B"] + [b"A"] * (protected + 1) + [b"B"]:
            raise SystemExit("Unexpected datagram sequence at the local endpoint")
    if reboot:
        print("PASS lockdown persisted across emulator restart")
    if tunnel:
        print("PASS IPv4 and IPv6 fixture tunnel connected, disconnected and reconnected")
        print("PASS disabled VPN detected with lockdown retained")
    if managed:
        print("PASS managed app suspended and restored by automatic checks, dialer retained")
    print("PASS ordinary and management TCP and UDP before, during and after VPN outage")


if __name__ == "__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port",type=int,choices=(5586,5588,5590),default=5590)
    mode=parser.add_mutually_exclusive_group()
    mode.add_argument("--managed", action="store_true", help="Test automatic suspension on a fresh owner with the fixture app")
    mode.add_argument("--tunnel", action="store_true", help="Exercise a restricted dual-stack test tunnel")
    mode.add_argument("--reboot", action="store_true", help="Reboot the disposable emulator during lockdown")
    args=parser.parse_args()
    SERIAL=f"emulator-{args.port}"
    main(args.reboot, args.tunnel, args.managed)
