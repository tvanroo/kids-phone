"""Run only on the isolated KidsPair emulator with both instrumentation APKs."""
import argparse
import socketserver
import subprocess
import threading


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


def main():
    if adb("emu", "avd", "name").splitlines()[0] != "KidsPair":
        raise SystemExit("Expected disposable KidsPair emulator")
    accounts = adb("shell", "dumpsys", "account").splitlines()
    if [line.strip() for line in accounts if line.strip().startswith("Accounts:")] != ["Accounts: 0"]:
        raise SystemExit("Expected no accounts")
    address = ("127.0.0.1", 18468)
    with Loopback(address, Marker) as server, socketserver.UDPServer(address, DatagramMarker) as udp:
        udp.packets = []
        threading.Thread(target=udp.serve_forever, daemon=True).start()
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            result = adb("shell", "am", "instrument", "-w", "-e", "class",
                       "org.kidsphone.agent.OutageTest", "-e", "outage", "disposable",
                       "org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner",
                       timeout=150)
            if "OK (1 test)" not in result:
                raise SystemExit("Outage instrumentation failed. Review the isolated test runner locally.")
        finally:
            server.shutdown()
            udp.shutdown()
        # Both UIDs before and after, plus three agent connections during the outage.
        if server.connections != 7:
            raise SystemExit("Unexpected connection count at the local endpoint")
        if udp.packets != [b"A", b"B", b"A", b"A", b"A", b"A", b"B"]:
            raise SystemExit("Unexpected datagram sequence at the local endpoint")
    print("PASS ordinary and management TCP and UDP before, during and after VPN outage")


if __name__ == "__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port",type=int,choices=(5586,5588,5590),default=5590)
    SERIAL=f"emulator-{parser.parse_args().port}"
    main()
