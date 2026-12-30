"""apk-test [web|wifi|setup]...: the APKs in an Android emulator, locked in a kiosk.

web   A build with the Netsam apps' options, on this repo's own docs site
      instead of their login page: the photo button, a file field, links, the
      map link.
wifi  Joining a network with a wrong and a right password, Wi-Fi off and on.
setup  phone-setup on the new phone: the first run changes it, the second nothing.

Needs KVM and the internet, and takes a few minutes. No test named: all.
The screen and log of each failure and the emulator's log are in .apk-tests/.
"""

import argparse
import base64
import json
import os
import re
import shutil
import socket
import struct
import subprocess
import sys
import time
import urllib.request
import zlib
from pathlib import Path

PORT = 5580
SERIAL = f"emulator-{PORT}"
DEVTOOLS = 9343
OUT = Path.cwd() / ".apk-tests"
SDK = Path(os.environ["APK_TEST_SDK"])
OWNER = "systems.external.kiosktest"
WEB = "systems.external.androidapk.test"
WIFI = "systems.external.wifi"
MAPS = "com.google.android.apps.maps"
SSID, PASSWORD = "WarehouseWifi", "warehouse123"

# An adb server of its own: the user's keeps its devices.
ENV = {
    **os.environ,
    "ANDROID_SDK_ROOT": str(OUT / "sdk"),
    "ANDROID_HOME": str(OUT / "sdk"),
    "ANDROID_USER_HOME": str(OUT / "home"),
    "ANDROID_AVD_HOME": str(OUT / "home/avd"),
    "ANDROID_ADB_SERVER_PORT": "5047",
}


class Failure(Exception):
    pass


def adb(*args, timeout=60):
    command = [SDK / "platform-tools/adb", "-s", SERIAL, *args]
    try:
        return subprocess.run(command, env=ENV, capture_output=True, text=True, errors="replace", timeout=timeout).stdout
    except subprocess.TimeoutExpired:
        return ""


def shell(command, timeout=60):
    return adb("shell", command, timeout=timeout)


def wait(what, probe, seconds=30, every=1.0):
    """The probe's first true answer; a failure when none comes in time."""
    end = time.monotonic() + seconds
    while True:
        answer = probe()
        if answer:
            return answer
        if time.monotonic() > end:
            raise Failure(f"{what}: not within {seconds} s; on screen: {' | '.join(texts())[:300]}")
        time.sleep(every)


# ---- The emulator


def access_points(conf):
    """hostapd's file with two WPA2 networks. With one, the emulator's radio stays silent."""
    text = conf.replace("\nssid=AndroidWifi\n", f"\nssid={SSID}\n")
    wpa = "\nwpa=2\nwpa_key_mgmt=WPA-PSK\nrsn_pairwise=CCMP\nwpa_passphrase={}\n"
    second = "\nbss=wlan1_1\nbssid=00:13:10:85:fe:02\nssid=Neighbour"
    return text + wpa.format(PASSWORD) + second + wpa.format("neighbour123")


def prepare():
    """A copy of the emulator with an access point of ours, and a new phone."""
    sdk = OUT / "sdk"
    marker = OUT / "sdk-source"
    if not marker.exists() or marker.read_text() != str(SDK):
        if sdk.exists():
            subprocess.run(["chmod", "-R", "u+w", sdk], check=True)
            shutil.rmtree(sdk)
        sdk.mkdir(parents=True)
        for item in SDK.iterdir():
            if item.name != "emulator":
                (sdk / item.name).symlink_to(item)
        source = (SDK / "emulator").resolve()
        subprocess.run(["cp", "-rL", "--reflink=auto", source, sdk / "emulator"], check=True)
        subprocess.run(["chmod", "-R", "u+w", sdk / "emulator"], check=True)
        # nixpkgs' wrapper names the store's emulator, which reads the store's hostapd.conf.
        wrapper = sdk / "emulator/emulator"
        wrapper.write_text(wrapper.read_text().replace(f"{source}/", f"{sdk}/emulator/"))
        conf = sdk / "emulator/lib/hostapd.conf"
        conf.write_text(access_points(conf.read_text()))
        marker.write_text(str(SDK))
    avd = OUT / "home/avd/t.avd"
    shutil.rmtree(avd, ignore_errors=True)
    avd.mkdir(parents=True)
    settings = {
        "AvdId": "t",
        "PlayStore.enabled": "false",
        "abi.type": "x86_64",
        "hw.cpu.arch": "x86_64",
        "hw.cpu.ncore": "4",
        "hw.ramSize": "3072",
        "hw.lcd.density": "320",
        "hw.lcd.width": "720",
        "hw.lcd.height": "1280",
        "hw.camera.back": "emulated",
        "hw.camera.front": "none",
        "hw.keyboard": "yes",
        "disk.dataPartition.size": "6442450944",
        "image.sysdir.1": os.environ["APK_TEST_IMAGE"] + "/",
        "tag.id": "google_apis",
    }
    (avd / "config.ini").write_text("".join(f"{key} = {value}\n" for key, value in settings.items()))
    (OUT / "home/avd/t.ini").write_text(f"avd.ini.encoding=UTF-8\npath={avd}\n")


def boot():
    log = open(OUT / "emulator.log", "w")
    command = [
        OUT / "sdk/emulator/emulator", "-avd", "t", "-port", str(PORT), "-no-window", "-no-audio", "-no-boot-anim",
        "-no-snapshot", "-gpu", "swiftshader_indirect",
        # The emulator's own hostapd, not the netsim one, which has only an open network.
        "-feature", "-WiFiPacketStream",
    ]  # fmt: skip
    emulator = subprocess.Popen(command, env=ENV, stdout=log, stderr=log, stdin=subprocess.DEVNULL)
    end = time.monotonic() + 180
    while shell("getprop sys.boot_completed", timeout=5).strip() != "1":
        if emulator.poll() is not None or time.monotonic() > end:
            stop(emulator)
            sys.exit(f"apk-test: the emulator did not start: {OUT / 'emulator.log'}")
        time.sleep(2)
    return emulator


def stop(emulator):
    adb("emu", "kill", timeout=10)
    try:
        emulator.wait(20)
    except subprocess.TimeoutExpired:
        emulator.kill()
    subprocess.run([SDK / "platform-tools/adb", "kill-server"], env=ENV, capture_output=True)


def install():
    for variable in ("APK_TEST_KIOSK", "APK_TEST_WEB", "APK_TEST_WIFI"):
        wait(f"install {variable}", lambda: "Success" in adb("install", "-r", os.environ[variable], timeout=120), 90, 3)

    def owned():
        shell(f"dpm set-device-owner {OWNER}/.OwnerReceiver")
        return OWNER in shell("dpm list-owners")

    # Refused while the new phone is still setting itself up.
    wait("the kiosk app as device owner", owned, 60, 3)
    wait("mobile data", lambda: "VALIDATED" in shell("dumpsys connectivity | grep NetworkAgentInfo"), 90, 3)


# ---- The screen


def nodes():
    return re.findall(r"<node [^>]*>", adb("exec-out", "uiautomator", "dump", "/dev/tty", timeout=25))


def texts():
    return [text for node in nodes() for text in re.findall(r' text="([^"]+)"', node)]


def shows(text):
    return lambda: any(re.search(text, shown) for shown in texts())


def spot(pattern):
    """The centre of the first node that matches."""
    for node in nodes():
        if re.search(pattern, node):
            left, top, right, bottom = map(int, re.findall(r"\d+", re.search(r'bounds="([^"]*)"', node)[1]))
            if bottom - top > 4:
                return (left + right) // 2, (top + bottom) // 2
    return None


def tap(pattern, seconds=15):
    x, y = wait(f"tap {pattern}", lambda: spot(pattern), seconds)
    shell(f"input tap {x} {y}")


def type_in(pattern, text):
    """Type into a field, and look that the text arrived: input has been lost on a busy emulator."""
    tap(pattern)
    time.sleep(1)
    shell(f"input text {text}")
    wait("typing", lambda: any("EditText" in node and len(re.search(r' text="([^"]*)"', node)[1]) == len(text) for node in nodes()), 10)


def top():
    found = re.search(r"topResumedActivity=\S+ \S+ (\S+)", shell("dumpsys activity activities"))
    return found[1] if found else ""


def locked():
    return "mLockTaskModeState=LOCKED" in shell("dumpsys activity activities")


def kiosk(app, also=None):
    # The last test's apps: Android closes them when the lock's list changes, under the new one's feet.
    shell("input keyevent HOME; " + "; ".join(f"am force-stop {other}" for other in (WEB, WIFI, MAPS)))
    extra = f" --es also {also}" if also else ""

    def started():
        shell(f"input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard; am start -n {OWNER}/.KioskActivity --es app {app}{extra}")
        time.sleep(4)
        return app in top() or "permissioncontroller" in top()

    wait(f"start {app}", started, 60)
    wait("the kiosk lock", locked, 10)


# ---- The page, over the WebView's devtools (on in a userdebug image)


def js(expression):
    pid = shell(f"pidof {WEB}").strip()
    adb("forward", f"tcp:{DEVTOOLS}", f"localabstract:webview_devtools_remote_{pid}")
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{DEVTOOLS}/json", timeout=5) as answer:
            page = json.load(answer)[0]["webSocketDebuggerUrl"]
        with socket.create_connection(("127.0.0.1", DEVTOOLS), timeout=10) as connection:
            return evaluate(connection, "/" + page.split("/", 3)[3], expression)
    except (OSError, IndexError, KeyError, ValueError, struct.error):
        return None  # no page yet, or it is changing


def evaluate(connection, path, expression):
    key = base64.b64encode(os.urandom(16)).decode()
    connection.sendall(
        f"GET {path} HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
        f"Sec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\n\r\n".encode()
    )
    stream = connection.makefile("rb")
    while stream.readline().strip():
        pass
    params = {"expression": expression, "returnByValue": True}
    message = json.dumps({"id": 1, "method": "Runtime.evaluate", "params": params}).encode()
    message = message.ljust(126)  # from this size on the length has two bytes
    connection.sendall(b"\x81\xfe" + struct.pack(">H", len(message)) + bytes(4) + message)
    size = stream.read(2)[1] & 127
    if size == 126:
        size = struct.unpack(">H", stream.read(2))[0]
    elif size == 127:
        size = struct.unpack(">Q", stream.read(8))[0]
    return json.loads(stream.read(size))["result"]["result"].get("value")


def host():
    return js("location.host")


def page(app_also=None):
    kiosk(WEB, app_also)
    wait("the start page", lambda: js("document.readyState") == "complete" and host() == "android-apk.external.systems", 60)


def fill(element):
    """Put one element over the whole page and tap it: a real tap, as pages ask for."""
    wait("the page", lambda: js(f"document.body.innerHTML = {json.dumps(element)}; 'ok'") == "ok", 15)
    time.sleep(1)
    shell("input tap 360 700")


COVER = "position:fixed;inset:0;z-index:99;background:#fff"


def file_field(attributes):
    fill(f'<label style="{COVER}">field<input id=f type=file {attributes}></label>')


def link(address):
    fill(f'<a style="{COVER}" target=_blank href="{address}">link</a>')


# ---- The tests


def photo():
    """A photo field opens the camera, and the photo arrives in the page."""
    shell(f"pm grant {WEB} android.permission.CAMERA")
    page()
    file_field("accept=image/*")
    wait("the camera", lambda: "camera" in top().lower(), 20)
    camera = top().split("/")[0]
    for permission in ("CAMERA", "RECORD_AUDIO", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION"):
        shell(f"pm grant {camera} android.permission.{permission}")

    def taken():
        if js("document.getElementById('f').files.length") == 1:
            return True
        button = spot(r'resource-id="[^"]*(done_button|confirm_button|shutter_button)"|text="(NEXT|Next|OK|Got it)"')
        if button:
            shell(f"input tap {button[0]} {button[1]}")
        return False

    wait("the photo in the page", taken, 60, 2)
    if not js("document.getElementById('f').files[0].size > 1000"):
        raise Failure("the photo is empty")


def file():
    """A field for other files opens the file picker, not the camera (PR #12 blocked it)."""
    page()
    file_field("accept=.csv,text/csv")
    wait("the file picker", lambda: "documentsui" in top(), 20)
    shell("input keyevent BACK")
    wait("back in the app", lambda: WEB in top(), 15)


def links():
    """An https link to another site opens in the app and BACK returns; plain http stays blocked."""
    page()
    link("https://example.com/")
    wait("the other site", lambda: host() == "example.com", 30)
    if WEB not in top():
        raise Failure(f"the link left the app for {top()}")
    shell("input keyevent BACK")
    wait("back on the start page", lambda: host() == "android-apk.external.systems", 20)
    page()
    link("http://example.com/")
    time.sleep(4)
    if host() != "android-apk.external.systems":
        raise Failure(f"plain http opened {host()}")


def maps():
    """A Google Maps link opens the Maps app when the kiosk shows it, else the map in this app."""
    address = "https://www.google.com/maps/search/?api=1&query=Austin"
    page()
    link(address)
    wait("the map in the app", lambda: (host() or "").endswith("google.com"), 40)
    if WEB not in top():
        raise Failure(f"the map left the app for {top()}")
    page(MAPS)
    link(address)
    wait("the Maps app", lambda: MAPS in top(), 30)
    if not locked():
        raise Failure("the kiosk lock is gone")


def listed(name):
    """The emulator shows one of its two networks per scan: scan until this one is there."""

    def seen():
        found = spot(f'text="{name}"')
        if not found:
            shell("cmd wifi start-scan")
        return found

    return wait(f"{name} in the list", seen, 60, 2)


def wifi():
    """Location asked, a short and a wrong password refused, the right one joins, off and on."""
    kiosk(WIFI)
    tap('text="While using the app"')
    x, y = listed(SSID)
    shell(f"input tap {x} {y}")
    for password, answer in (("abc", "at least 8"), ("wrongpass99", "Wrong password"), (PASSWORD, f"Connected to {SSID}")):
        type_in('class="android.widget.EditText"', password)
        tap('text="Connect"')
        wait(f"{answer} after {password}", shows(answer), 45, 2)
    if f'Wifi is connected to "{SSID}"' not in shell("cmd wifi status"):
        raise Failure("the app says connected, Android does not")
    shell("svc wifi disable")
    tap('text="Turn on Wi-Fi"')

    def again():
        shell("cmd wifi start-scan")  # which of the two networks a scan sees is chance
        return shows(f"Connected to {SSID}")()

    wait("joined again by itself", again, 90, 3)
    if not locked():
        raise Failure("the kiosk lock is gone")


def png(width, height):
    """A blue picture."""

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    rows = (b"\0" + b"\x10\x40\xc0" * width) * height
    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b"")


def setup():
    """The first run sets everything, the second changes nothing, the third repairs one setting, --done closes the phone."""
    picture = OUT / "wallpaper.png"
    picture.write_bytes(png(720, 1280))
    command = ["phone-setup", "--any", "--phone", SERIAL, "--wallpaper", picture]
    env = {**ENV, "PHONE_SETUP_ADB": str(SDK / "platform-tools/adb")}

    def run(expected, *more):
        done = subprocess.run([*command, *more], env=env, capture_output=True, text=True, timeout=300)
        (OUT / "phone-setup.txt").write_text(done.stdout + done.stderr)
        if done.returncode or not re.search(expected, done.stdout):
            wrong = [line.strip() for line in done.stdout.splitlines() if "FAIL" in line or "changed" in line]
            raise Failure(f"no {expected!r}: {' | '.join(wrong) or done.stderr[-300:]}")

    run(r"changed +wallpaper")
    run(r": OK, 0 changed")
    shell("settings put system accelerometer_rotation 1")
    run(r": OK, 1 changed")
    if "systems.external.setup" in shell("pm list packages"):
        raise Failure("the wallpaper app is still installed")
    run(r"changed +debugging off", "--done")  # last: nothing reaches the phone after it


# The web tests run first: they use the phone's mobile data, and the joined Wi-Fi has no internet.
TESTS = {"web": [photo, file, links, maps], "wifi": [wifi], "setup": [setup]}


def main():
    parser = argparse.ArgumentParser(prog="apk-test", description=__doc__, formatter_class=argparse.RawTextHelpFormatter)
    parser.add_argument("groups", nargs="*", metavar="web|wifi|setup")
    groups = parser.parse_args().groups or list(TESTS)
    if set(groups) - set(TESTS):
        parser.error(f"no test {' '.join(sorted(set(groups) - set(TESTS)))}")
    if not os.access("/dev/kvm", os.W_OK):
        sys.exit("apk-test: no KVM on this machine")
    OUT.mkdir(exist_ok=True)
    for old in [*OUT.glob("*.png"), *OUT.glob("*.log")]:
        old.unlink()
    prepare()
    emulator = boot()
    failed = 0
    try:
        install()
        for test in [test for group in TESTS if group in groups for test in TESTS[group]]:
            start = time.monotonic()
            shell("logcat -b crash -c")
            try:
                test()
                crash = [line for line in shell("logcat -b crash -d").splitlines() if "Process: systems.external" in line]
                if crash:
                    raise Failure(crash[0])
                verdict = "pass"
            except Failure as failure:
                failed += 1
                verdict = f"FAIL {failure}"
                picture = subprocess.run(
                    [SDK / "platform-tools/adb", "-s", SERIAL, "exec-out", "screencap", "-p"], env=ENV, capture_output=True
                )
                (OUT / f"{test.__name__}.png").write_bytes(picture.stdout)
                (OUT / f"{test.__name__}.log").write_text(adb("logcat", "-d", "-t", "4000"))
            print(f"{test.__name__:6} {time.monotonic() - start:4.0f} s  {verdict}", flush=True)
    except Failure as failure:
        sys.exit(f"apk-test: the phone is not ready: {failure}")
    finally:
        stop(emulator)
    print(f"apk-test: {failed} failed, see {OUT}" if failed else "apk-test: all passed")
    sys.exit(bool(failed))


if __name__ == "__main__":
    main()
