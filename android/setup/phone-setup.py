"""phone-setup: the fleet's Android settings on every connected phone.

phone-setup                      set up the connected phones (USB or Wi-Fi)
phone-setup --check              only say what differs, change nothing
phone-setup --done               the same setup, then USB and Wireless debugging off
phone-setup pair ADDRESS:PORT    pair a phone over Wi-Fi (asks for its code)
phone-setup connect ADDRESS:PORT connect to a paired phone over Wi-Fi

It reads every setting first and writes only what differs, so a second run
changes nothing. Afterwards it reads everything back and fails when a value
did not stay. Phones that MDMesh does not manage are left alone (--any).
"""

import argparse
import hashlib
import os
import re
import subprocess
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ADB = os.environ.get("PHONE_SETUP_ADB", "adb")
APP = os.environ.get("PHONE_SETUP_APP", "")
APP_ID = "systems.external.setup"
AGENT = "com.mdmesh"
PUSHED = "/data/local/tmp/phone-setup-wallpaper"
# Where the phone remembers which picture was set: Android does not let us read it back.
MARK = "phone_setup_wallpaper"

# (name, table, key, value). Order matters: automatic brightness goes off
# before the level is set, or Android writes its own level over ours.
SETTINGS = [
    ("automatic brightness off", "system", "screen_brightness_mode", "0"),
    ("brightness 100%", "system", "screen_brightness", "255"),
    ("screen timeout 30 minutes", "system", "screen_off_timeout", "1800000"),
    ("rotation off", "system", "accelerometer_rotation", "0"),
    ("upright", "system", "user_rotation", "0"),
    ("lock screen: no notifications", "secure", "lock_screen_show_notifications", "0"),
    ("lock screen: no private text", "secure", "lock_screen_allow_private_notifications", "0"),
    ("notification dots off", "secure", "notification_badging", "0"),
    ("notification light off", "system", "notification_light_pulse", "0"),
    ("12-hour clock", "system", "time_12_24", "12"),
    ("Emergency SOS gesture off", "secure", "emergency_gesture_enabled", "0"),
    ("hold Home for assistant off", "secure", "assist_long_press_home_enabled", "0"),
    ("hold Power: power menu", "global", "power_button_long_press", "1"),
    ("prevent ringing off", "secure", "volume_hush_gesture", "0"),
    ("refresh rate at most 60 Hz", "system", "peak_refresh_rate", "60.0"),
    ("refresh rate at least 60 Hz", "system", "min_refresh_rate", "60.0"),
]
# Ulefone's own settings, read from a RugKing 4 Pro.
ULEFONE = [
    ("refresh rate 60 Hz (Ulefone)", "global", "unisoc.display_refreshrate", "60"),
    ("network speed shown", "system", "pri_speed_network", "1"),
    ("charging animation Explore", "secure", "prize_charging_ani_style", "0"),
]
VOLUMES = {0: "VOICE_CALL", 2: "RING", 3: "MUSIC", 4: "ALARM", 5: "NOTIFICATION"}
NAVBAR = "com.android.internal.systemui.navbar"

BY_HAND = """Still by hand on each phone, no command reaches them:
  crisis alerts, earthquake alerts, unknown tracker alerts, emergency location
Then: phone-setup --done, which turns USB and Wireless debugging off."""


class Failure(Exception):
    pass


def adb(*args, serial=None, timeout=60):
    command = [ADB, *(["-s", serial] if serial else []), *args]
    try:
        done = subprocess.run(
            command, capture_output=True, text=True, errors="replace", timeout=timeout, stdin=subprocess.DEVNULL
        )
    except subprocess.TimeoutExpired:
        raise Failure(f"no answer to adb {args[0]} in {timeout} s") from None
    return done.returncode, (done.stdout + done.stderr).replace("\r", "").strip()


class Phone:
    def __init__(self, serial):
        self.serial = serial
        self.lines = []
        self.failed = False

    def shell(self, command, timeout=60):
        code, text = adb("shell", command, serial=self.serial, timeout=timeout)
        if code and re.search(r"^(adb: |error: )", text):
            raise Failure(text.splitlines()[0])
        return text

    def say(self, verdict, name, detail=""):
        self.failed |= verdict == "FAIL"
        self.lines.append(f"  {verdict:8} {name}{f': {detail}' if detail else ''}")

    # ---- Reading: {name: (value now, value wanted, command that sets it)}

    def state(self):
        settings = SETTINGS + (ULEFONE if self.brand == "ulefone" else [])
        found = {}
        for table in ("system", "secure", "global"):
            lines = self.shell(f"settings list {table}").splitlines()
            found[table] = dict(line.split("=", 1) for line in lines if "=" in line)
        state = {
            name: (found[table].get(key, "not set"), value, f"settings put {table} {key} {value}")
            for name, table, key, value in settings
        }
        state["3-button navigation"] = (
            found["secure"].get("navigation_mode", "not set"),
            "0",
            f"cmd overlay enable-exclusive --category {NAVBAR}.threebutton",
        )
        listeners = [each for each in found["secure"].get("enabled_notification_listeners", "").split(":") if "/" in each]
        state["notification access: no apps"] = (
            " ".join(listeners) or "none",
            "none",
            "; ".join(f"cmd notification disallow_listener '{each}'" for each in listeners),
        )
        audio = self.shell("dumpsys audio")
        for number, stream in VOLUMES.items():
            block = re.search(rf"^- STREAM_{stream}:.*?^\s+Max: (\d+).*?streamVolume:(\d+)", audio, re.M | re.S)
            if not block:
                raise Failure(f"cannot read the {stream} volume")
            most, now = block.groups()
            state[f"volume {stream.lower().replace('_', ' ')}"] = (now, most, f"cmd audio set-volume {number} {most}")
        self.mark = found["global"].get(MARK, "")
        return state

    def wallpaper_id(self):
        """The id of the picture on both screens, or nothing when the lock screen has its own."""
        text = self.shell("dumpsys wallpaper")
        both = re.search(r"System wallpaper state:\s+User 0: id=(\d+): mWhich=3\b", text)
        return both and both[1]

    # ---- Writing

    def settle(self, check):
        first = state = self.state()
        # Android may answer one change with another (brightness): look again.
        for _ in range(3):
            wrong = {name: item for name, item in state.items() if item[0] != item[1]}
            if check or not wrong:
                break
            for _, _, command in wrong.values():
                self.shell(command)
            time.sleep(4)
            state = self.state()
        for name, (now, wanted, _) in state.items():
            before = first[name][0]
            if now == wanted:
                self.say("ok" if before == wanted else "changed", name, "" if before == wanted else f"was {before}")
            else:
                self.say("differs" if check else "FAIL", name, f"{now}, wanted {wanted}")

    def wallpaper(self, picture, check):
        digest = hashlib.sha256(picture.read_bytes()).hexdigest()[:16]
        now = self.wallpaper_id()
        if now and self.mark == f"{digest}-{now}":
            self.say("ok", "wallpaper")
            return
        if check:
            self.say("differs", "wallpaper", "not set by phone-setup, or another picture")
            return
        try:
            code, text = adb("install", "-r", APP, serial=self.serial, timeout=180)
            if "Success" not in text:
                raise Failure(f"the wallpaper app did not install: {text[-200:]}")
            code, text = adb("push", str(picture), PUSHED, serial=self.serial, timeout=180)
            if code:
                raise Failure(f"the picture did not copy: {text[-200:]}")
            self.shell(f"chmod 644 {PUSHED}")
            # 0x10000020: in the foreground queue, and also to an app never opened.
            answer = self.shell(f"am broadcast -f 0x10000020 -n {APP_ID}/.WallpaperReceiver", timeout=90)
        finally:
            adb("shell", f"rm -f {PUSHED}", serial=self.serial)
            adb("uninstall", APP_ID, serial=self.serial)
        new = self.wallpaper_id()
        if 'data="set"' not in answer or not new or new == now:
            self.say("FAIL", "wallpaper", answer[-200:])
            return
        self.shell(f"settings put global {MARK} {digest}-{new}")
        self.say("changed", "wallpaper")

    def close(self):
        """Debugging off. The phone stops answering, and that is the proof."""
        if self.failed:
            self.say("skipped", "debugging off", "something failed, so the phone stays reachable")
            return
        # USB last: it ends this connection.
        adb("shell", "settings put global adb_wifi_enabled 0; settings put global adb_enabled 0", serial=self.serial)
        for _ in range(10):
            time.sleep(2)
            try:
                code, text = adb("shell", "echo here", serial=self.serial, timeout=10)
            except Failure:
                continue
            if code and "here" not in text:
                self.say("changed", "debugging off")
                return
        self.say("FAIL", "debugging off", "the phone still answers")

    def run(self, options):
        try:
            self.brand = self.shell("getprop ro.product.brand").lower()
            self.model = self.shell("getprop ro.product.model")
            if not options.any and AGENT not in self.shell("dpm list-owners"):
                raise Failure("MDMesh does not manage this phone: nothing changed (--any sets it up anyway)")
            self.settle(options.check)
            self.wallpaper(options.wallpaper, options.check)
            if options.done:
                self.close()
        except Failure as failure:
            self.say("FAIL", "phone", str(failure))
        return self

    def report(self):
        changed = sum(line.startswith("  changed") for line in self.lines)
        differs = sum(line.startswith("  differs") for line in self.lines)
        verdict = "FAILED" if self.failed else f"{differs} differ" if differs else f"OK, {changed} changed"
        print(f"\n{getattr(self, 'model', 'phone')} ({self.serial}): {verdict}")
        print("\n".join(self.lines), flush=True)


def connected(only):
    """The phones that answer, each once even when on USB and Wi-Fi, and what is wrong with the others."""
    phones, problems, seen = [], [], set()
    _, text = adb("devices")
    rows = [line.split("\t") for line in text.splitlines() if "\t" in line]
    # USB first: it is faster, and stays when Wireless debugging goes off.
    for serial, status in sorted(rows, key=lambda row: ":" in row[0] or "_adb-tls" in row[0]):
        if only and serial not in only:
            continue
        if serial.startswith("emulator-") and not only:
            continue
        if status == "unauthorized":
            problems.append(f"{serial}: unlock it and tap Allow on its USB debugging question, then run this again")
        elif status != "device":
            problems.append(f"{serial}: {status}: plug it in again")
        else:
            _, hardware = adb("shell", "getprop ro.serialno", serial=serial)
            if hardware not in seen:
                seen.add(hardware)
                phones.append(Phone(serial))
    problems += [f"{serial}: not connected" for serial in (only or []) if serial not in [row[0] for row in rows]]
    return phones, problems


def wireless(action, address):
    if not re.fullmatch(r"\S+:\d+", address or ""):
        sys.exit(f"usage: phone-setup {action} ADDRESS:PORT (both are on the phone's Wireless debugging screen)")
    code = [input("Pairing code on the phone: ").strip()] if action == "pair" else []
    _, text = adb(action, address, *code)
    print(text)
    if not re.search(r"^(Successfully paired|connected to|already connected)", text, re.M):
        sys.exit(1)
    if action == "pair":
        print("Now: phone-setup connect ADDRESS:PORT, with the port of the main Wireless debugging screen")


def main():
    parser = argparse.ArgumentParser(
        prog="phone-setup", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument("action", nargs="?", choices=["pair", "connect"])
    parser.add_argument("address", nargs="?", metavar="ADDRESS:PORT")
    parser.add_argument("--check", action="store_true", help="change nothing")
    parser.add_argument("--done", action="store_true", help="turn debugging off at the end, when all went well")
    parser.add_argument("--any", action="store_true", help="also phones MDMesh does not manage")
    parser.add_argument("--phone", action="append", metavar="SERIAL", help="only this one (repeat for more)")
    parser.add_argument("--wallpaper", type=Path, metavar="FILE", help="default: the BFS picture",
                        default=os.environ.get("PHONE_SETUP_WALLPAPER"))
    options = parser.parse_args()
    if options.done and (options.check or options.action):
        parser.error("--done goes with a setup, not with --check, pair or connect")
    try:
        if options.action:
            wireless(options.action, options.address)
            return
        if not options.wallpaper or not options.wallpaper.is_file():
            sys.exit(f"phone-setup: no picture {options.wallpaper}")
        phones, problems = connected(options.phone)
    except Failure as failure:
        sys.exit(f"phone-setup: {failure}")
    if not phones and not problems:
        sys.exit("phone-setup: no phone found: turn on USB debugging and use a cable that carries data")
    if phones:
        with ThreadPoolExecutor(8) as pool:
            for phone in pool.map(lambda phone: phone.run(options), phones):
                phone.report()
    for problem in problems:
        print(f"\nphone {problem}")
    if phones and options.done:
        print("\nTo reach a phone again: Developer options, USB debugging on.")
    elif phones and not options.check:
        print(f"\n{BY_HAND}")
    sys.exit(bool(problems) or any(phone.failed for phone in phones))


if __name__ == "__main__":
    main()
