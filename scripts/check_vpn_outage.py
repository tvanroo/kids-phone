"""Run only on the isolated KidsPair emulator with both instrumentation APKs."""
import socketserver
import subprocess
import threading


class Loopback(socketserver.TCPServer):
    allow_reuse_address = True
    connections = 0


class Marker(socketserver.BaseRequestHandler):
    def handle(self):
        self.server.connections += 1
        self.request.sendall(b"K")


def adb(*args, timeout=10):
    return subprocess.check_output(["adb", "-s", "emulator-5590", *args],
                                   timeout=timeout, text=True)


def main():
    if adb("emu", "avd", "name").splitlines()[0] != "KidsPair":
        raise SystemExit("Expected disposable KidsPair emulator")
    accounts = adb("shell", "dumpsys", "account").splitlines()
    if [line.strip() for line in accounts if line.strip().startswith("Accounts:")] != ["Accounts: 0"]:
        raise SystemExit("Expected no accounts")
    with Loopback(("127.0.0.1", 18468), Marker) as server:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            result = adb("shell", "am", "instrument", "-w", "-e", "class",
                       "org.kidsphone.agent.OutageTest", "-e", "outage", "disposable",
                       "org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner",
                       timeout=150)
            if "OK (1 test)" not in result:
                raise SystemExit(result)
        finally:
            server.shutdown()
        # Both UIDs before and after, plus three agent connections during the outage.
        if server.connections != 7:
            raise SystemExit("Unexpected connection count at the local endpoint")
    print("PASS ordinary and management connectivity before, during and after VPN outage")


if __name__ == "__main__":
    main()
