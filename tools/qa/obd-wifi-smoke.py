#!/usr/bin/env python3
"""Exercise the standalone launcher entry and Wi-Fi socket against a deterministic adapter."""

import os
import re
import socketserver
import subprocess
import threading
import time
import xml.etree.ElementTree as ET
from pathlib import Path


PACKAGE = "com.drivebridge.obd"
OUT = Path("obd-evidence")
OUT.mkdir(exist_ok=True)
RESPONSES = {
    "ATZ": "ELM327 v1.5", "ATE0": "OK", "ATL0": "OK", "ATS1": "OK", "ATH0": "OK", "ATSP0": "OK",
    "0100": "410008188000", "010D": "410D28", "010C": "410C1AF8", "0105": "41057B", "0111": "411180",
}
READINGS = ("Vehicle speed · 40 km/h", "Engine speed · 1726 rpm",
            "Coolant temperature · 83 °C", "Throttle position · 50.2%")
MISSING = tuple(value.split(" · ")[0] + " · Unavailable" for value in READINGS)


class Adapter(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True

    def __init__(self):
        self.lock = threading.Lock()
        self.mode = "live"
        self.commands = []
        self.connections = 0
        self.closed = 0
        self.invalid = []
        super().__init__(("127.0.0.1", 35000), Session)


class Session(socketserver.StreamRequestHandler):
    def handle(self):
        adapter = self.server
        self.request.settimeout(18)
        with adapter.lock:
            adapter.connections += 1
        request = bytearray()
        try:
            while len(request) < 32:
                char = self.rfile.read(1)
                if not char:
                    return
                if char != b"\r":
                    request.extend(char)
                    continue
                command = request.decode("ascii", errors="replace")
                request.clear()
                with adapter.lock:
                    adapter.commands.append(command)
                    mode = adapter.mode
                    if command not in RESPONSES:
                        adapter.invalid.append(command)
                        return
                if mode == "drop":
                    return
                value = RESPONSES[command]
                if mode == "missing" and command.startswith("01") and command != "0100":
                    value = "NO DATA"
                self.wfile.write((value + "\r>").encode("ascii"))
        finally:
            with adapter.lock:
                adapter.closed += 1


def adb(*args):
    try:
        return subprocess.run(["adb", *args], check=True, capture_output=True, text=True, timeout=30).stdout
    except subprocess.CalledProcessError as error:
        print(error.stdout, error.stderr, flush=True)
        raise


def screen():
    adb("shell", "uiautomator", "dump", "/sdcard/drivebridge-obd.xml")
    xml = adb("exec-out", "cat", "/sdcard/drivebridge-obd.xml")
    return xml, list(ET.fromstring(xml).iter("node"))


def await_screen(label, *expected):
    deadline = time.monotonic() + 38
    xml = ""
    observed = set()
    while time.monotonic() < deadline:
        try:
            xml, nodes = screen()
        except (ET.ParseError, subprocess.CalledProcessError):
            continue
        observed = {node.get("text") for node in nodes if node.get("package") == PACKAGE}
        if set(expected) <= observed:
            (OUT / f"{label}.xml").write_text(xml, encoding="utf-8")
            print(f"VERIFIED {label}", flush=True)
            return nodes
    (OUT / f"{label}.xml").write_text(xml, encoding="utf-8")
    raise AssertionError(f"{label}: expected {expected}, observed {sorted(str(item) for item in observed)}")


def tap(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    assert x2 > x1 and y2 > y1
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def tap_text(nodes, value):
    matches = [node for node in nodes if node.get("package") == PACKAGE and node.get("text") == value]
    assert len(matches) == 1, value
    tap(matches[0])


def tap_local_network_permission(label, action):
    deadline = time.monotonic() + 18
    xml = ""
    controllers = {"com.google.android.permissioncontroller", "com.android.permissioncontroller"}
    button_ids = {f"{controller}:id/permission_{action}_button" for controller in controllers}
    while time.monotonic() < deadline:
        try:
            xml, nodes = screen()
        except (ET.ParseError, subprocess.CalledProcessError):
            continue
        # Google builds report the Google package with AOSP resource IDs.
        matches = [node for node in nodes if node.get("package") in controllers
                   and node.get("resource-id") in button_ids and node.get("clickable") == "true"]
        if len(matches) == 1:
            (OUT / f"{label}.xml").write_text(xml, encoding="utf-8")
            tap(matches[0])
            print(f"VERIFIED {label}", flush=True)
            return
    (OUT / f"{label}.xml").write_text(xml, encoding="utf-8")
    raise AssertionError(f"Missing Android local network permission {action} button")


def wait_closed(adapter, count):
    end = time.monotonic() + 7
    while time.monotonic() < end:
        with adapter.lock:
            if adapter.closed == count:
                return
        time.sleep(0.1)
    raise AssertionError("Adapter session remained open")


def run(adapter):
    api = int(adb("shell", "getprop", "ro.build.version.sdk").strip())
    (OUT / "android-api.txt").write_text(f"{api}\n", encoding="ascii")
    assert api == int(os.environ.get("OBD_EXPECTED_API", api)), f"Unexpected Android API {api}"
    adb("shell", "wm", "size", "720x1280")
    adb("shell", "wm", "density", "160")
    adb("shell", "svc", "wifi", "enable")
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    apk = os.environ.get("OBD_APK", "app/build/outputs/apk/debug/app-debug.apk")
    adb("install", "-r", apk)
    resolved = adb("shell", "cmd", "package", "resolve-activity", "--brief", "-a",
                   "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-p", PACKAGE)
    entry = resolved.strip().splitlines()[-1]
    assert entry in (f"{PACKAGE}/.ObdActivity", f"{PACKAGE}/{PACKAGE}.ObdActivity"), resolved
    (OUT / "standalone-entry.txt").write_text(resolved, encoding="utf-8")
    launch = ("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN", "-c",
              "android.intent.category.LAUNCHER", "-f", "0x10200000", "-n", entry)
    adb(*launch)
    nodes = await_screen("standalone-launch", "DriveBridge OBD", "Connect to adapter", *MISSING)
    editors = [node for node in nodes if node.get("class") == "android.widget.EditText"]
    assert len(editors) == 2
    tap(editors[0])
    adb("shell", "input", "keyevent", "KEYCODE_MOVE_END", *(["KEYCODE_DEL"] * 16))
    adb("shell", "input", "text", "10.0.2.2")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    tap_text(await_screen("local-adapter-address", "10.0.2.2", "Connect to adapter"), "Connect to adapter")
    if api >= 37:
        tap_local_network_permission("android-local-network-deny", "deny")
        nodes = await_screen("permission-denied-without-data",
                             "Allow local network access to connect to the adapter.", *MISSING)
        with adapter.lock:
            assert adapter.connections == 0, "Permission denial opened the adapter socket"
        tap_text(nodes, "Connect to adapter")
        tap_local_network_permission("android-local-network-allow", "allow")
    await_screen("live-diagnostic-readings", "Live ECU data", *READINGS)

    with adapter.lock:
        adapter.mode = "missing"
    await_screen("missing-data-clears-readings", "Waiting for current ECU data", *MISSING)
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    wait_closed(adapter, 1)
    print("VERIFIED leaving-standalone-screen-closes-adapter", flush=True)
    with adapter.lock:
        adapter.mode = "live"
    adb(*launch)
    nodes = await_screen("idle-after-background", "Connect to adapter", *MISSING)
    with adapter.lock:
        assert adapter.connections == 1, "Background return started a connection"
    tap_text(nodes, "Connect to adapter")
    await_screen("manual-reconnect", "Live ECU data", *READINGS)
    with adapter.lock:
        adapter.mode = "drop"
    await_screen("disconnect-clears-readings", "Adapter connection ended. Check the adapter and connect again.", *MISSING)
    wait_closed(adapter, 2)
    with adapter.lock:
        assert not adapter.invalid, adapter.invalid
        assert set(adapter.commands) == set(RESPONSES)
    print("VERIFIED fixed-read-only-command-set", flush=True)


if __name__ == "__main__":
    with Adapter() as adapter:
        worker = threading.Thread(target=adapter.serve_forever, daemon=True)
        worker.start()
        try:
            run(adapter)
        finally:
            adapter.shutdown()
            (OUT / "fixture-commands.txt").write_text("\n".join(adapter.commands) + "\n", encoding="ascii")
