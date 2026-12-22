#!/usr/bin/env python3
"""Repeatable Android launch, PSS, and physical screen-off discharge measurements."""

import argparse
import csv
import json
import re
import shlex
import statistics
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from pathlib import Path


APP = "com.legion.orion.rebuild"
REMOTE = "/data/local/tmp/orion-bench"
RUNNING_STATES = {"Running", "NeedsYou", "Preparing", "Queued", "Starting", "Installing"}


class BenchmarkError(Exception):
    pass


class Device:
    def __init__(self, args):
        self.adb = args.adb
        self.serial = args.serial
        self.package = args.package
        if not self.serial:
            lines = self.run("devices", addressed=False).splitlines()
            devices = [line.split()[0] for line in lines if line.split()[1:] == ["device"]]
            if len(devices) != 1:
                raise BenchmarkError("Attach one authorized device or specify its serial with --serial.")
            self.serial = devices[0]
        if self.run("get-state").strip() != "device":
            raise BenchmarkError("ADB did not report an authorized device.")

    def run(self, *args, addressed=True, timeout=30):
        target = ["-s", self.serial] if addressed and self.serial else []
        complete = subprocess.run([self.adb, *target, *args], text=True, encoding="utf-8",
                                  errors="replace", capture_output=True, timeout=timeout)
        if complete.returncode:
            raise BenchmarkError(complete.stderr.strip() or "ADB reported command failure.")
        return complete.stdout

    def shell(self, command, timeout=30):
        return self.run("shell", command, timeout=timeout)

    def protect_sessions(self, allow_unverified):
        preference = f"run-as {self.package} cat shared_prefs/orion-shell.xml"
        try:
            root = ET.fromstring(self.shell(preference))
            state = json.loads(root.find("./string[@name='snapshot']").text)
            jobs, windows = state["jobs"], state["windows"]
        except (BenchmarkError, ET.ParseError, json.JSONDecodeError, AttributeError, KeyError, TypeError):
            if not allow_unverified:
                raise BenchmarkError("Could not verify Orion's open work. For a release install, close its tasks and editors, then rerun with --allow-unverified-state.")
            return
        if any(job.get("state") in RUNNING_STATES for job in jobs):
            raise BenchmarkError("Orion has active work. Finish or stop it before measuring cold launches.")
        if any(window.get("open", True) and window.get("type") == "Editor" for window in windows):
            raise BenchmarkError("Close Orion editor windows before measuring cold launches.")

    def component(self, override):
        if override:
            if not override.startswith(self.package + "/") or not re.fullmatch(r"[\w./$]+", override):
                raise BenchmarkError("--component must name an activity in the selected package.")
            return override
        resolved = self.shell(f"cmd package resolve-activity --brief {self.package}")
        for line in reversed(resolved.splitlines()):
            if line.startswith(self.package + "/") and re.fullmatch(r"[\w./$]+", line):
                return line
        raise BenchmarkError("No launcher activity resolved. Specify --component explicitly.")


def emit(value, output=None):
    content = json.dumps(value, indent=2) + "\n"
    if output:
        Path(output).write_text(content, encoding="utf-8")
    print(content, end="")


def parse_ttid(output):
    fields = dict(re.findall(r"(?m)^([A-Za-z]+):[ \t]*(.*?)\s*$", output))
    if fields.get("Status") != "ok" or fields.get("LaunchState", "COLD") != "COLD":
        return None
    millis = fields.get("TotalTime", "")
    return int(millis) if millis.isdecimal() and int(millis) > 0 else None


def parse_pss(output):
    summary = re.search(r"(?m)^\s*TOTAL PSS:\s*(\d+)", output)
    if not summary:
        summary = re.search(r"(?m)^\s*TOTAL\s+(\d+)", output)
    return int(summary[1]) if summary else None


def overview(device, cycles):
    remote_xml = f"{REMOTE}-ui-{time.monotonic_ns()}.xml"

    def nodes():
        device.shell(f"uiautomator dump {shlex.quote(remote_xml)}", timeout=14)
        try:
            return list(ET.fromstring(device.run("exec-out", "cat", remote_xml)).iter("node"))
        except ET.ParseError as error:
            raise BenchmarkError("Could not read Orion's navigation controls from Android.") from error

    def locate(snapshot, pattern):
        return next((node for node in snapshot if node.get("package") == device.package and
                     re.fullmatch(pattern, node.get("text") or node.get("content-desc") or "")), None)

    def tap(node):
        if node is None:
            raise BenchmarkError("Orion's expected desktop control is missing. Begin on the home desktop.")
        bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
        if not bounds:
            raise BenchmarkError("Orion's navigation control has invalid screen bounds.")
        left, top, right, bottom = map(int, bounds.groups())
        if right <= left or bottom <= top:
            raise BenchmarkError("Orion's navigation control is clipped off the display.")
        device.shell(f"input tap {(left + right) // 2} {(top + bottom) // 2}")

    try:
        current = nodes()
        home = locate(current, r"Windows, \d+ open")
        if home is None:
            raise BenchmarkError("Begin on Orion Home with at least one open window.")
        count = int(re.search(r"\d+", home.get("text") or home.get("content-desc")).group())
        device.shell(f"dumpsys gfxinfo {device.package} reset")
        for _ in range(cycles):
            tap(locate(current, r"Windows, \d+ open"))
            opened = nodes()
            if locate(opened, "Windows|Recent Apps") is None or locate(opened, f"{count} open") is None:
                raise BenchmarkError("Recent Apps did not open. Discarding this frame sample.")
            tap(locate(opened, "Done"))
            current = nodes()
            if locate(current, f"Windows, {count} open") is None:
                raise BenchmarkError("Window count or foreground changed. Discarding this frame sample.")
        statistics_text = device.shell(f"dumpsys gfxinfo {device.package}")
        frame_count = re.search(r"(?m)^\s*Total frames rendered:\s*(\d+)", statistics_text)
        jank_count = re.search(r"(?m)^\s*Janky frames:\s*(\d+)", statistics_text)
        p95 = re.search(r"(?m)^\s*95th percentile:\s*(\d+)ms", statistics_text)
        if not frame_count or not jank_count or not p95 or int(frame_count[1]) == 0:
            raise BenchmarkError("Android did not return complete frame timing data.")
        return {"cycles": cycles, "windows": count, "frames": int(frame_count[1]), "janky_frames": int(jank_count[1]),
                "p95_ms": int(p95[1])}
    finally:
        device.shell(f"rm -f {shlex.quote(remote_xml)}")


def measure(args, device):
    device.protect_sessions(args.allow_unverified_state)
    component = device.component(args.component)
    launches = []
    for _ in range(args.cold_runs):
        result = device.shell("am start -W -S -n " + shlex.quote(component), timeout=50)
        launches.append(parse_ttid(result))
        time.sleep(args.settle)
    valid = [millis for millis in launches if millis is not None]
    if len(valid) < min(3, args.cold_runs):
        raise BenchmarkError(f"Only {len(valid)} of {args.cold_runs} launches returned a valid cold TTID. No aggregate reported.")
    pss = []
    for _ in range(args.pss_samples):
        amount = parse_pss(device.shell(f"dumpsys meminfo {device.package}"))
        if amount is None or amount <= 0:
            raise BenchmarkError("Android did not return a valid app PSS sample.")
        pss.append(amount)
        if len(pss) < args.pss_samples:
            time.sleep(1)
    result = {
        "kind": "orion-speed-ram", "serial": device.serial, "package": device.package,
        "cold_ttid_ms": {"samples": launches, "median": statistics.median(valid)},
        "app_pss_kib": {"samples": pss, "median": statistics.median(pss)},
        "settle_seconds": args.settle,
    }
    if args.overview_cycles:
        result["overview"] = overview(device, args.overview_cycles)
    emit(result, args.output)


# Runs on the device without an ADB connection. Uses Android's actual charging state and charge counter.
BATTERY_SCRIPT = r'''#!/system/bin/sh
interval=$1
duration=$2
unplug_timeout=$3
fail() { printf 'ERROR %s\n' "$1"; exit 1; }
uptime_seconds() { cut -d ' ' -f 1 /proc/uptime | cut -d . -f 1; }
battery_dump() {
    battery=$(dumpsys battery) || fail 'dumpsys battery failed'
    case "$battery" in *'UPDATES STOPPED'*) fail 'Android battery service is in simulation mode';; esac
    powered=$(printf '%s\n' "$battery" | awk '/powered:/ { if ($NF == "true") active = 1; found = 1 } END { if (!found) exit 1; print (active ? "yes" : "no") }') || fail 'power-source status unavailable'
    charge=$(printf '%s\n' "$battery" | awk '/Charge counter:/ { print $NF; exit }')
    case "$charge" in ''|*[!0-9]*) fail 'charge counter unavailable';; esac
    [ "$charge" -gt 0 ] || fail 'charge counter unavailable'
    level=$(printf '%s\n' "$battery" | awk '/^[[:space:]]*level:/ { print $NF; exit }')
    temp=$(printf '%s\n' "$battery" | awk '/^[[:space:]]*temperature:/ { print $NF; exit }')
}
screen_state() {
    power=$(dumpsys power) || fail 'dumpsys power failed'
    display_state=$(printf '%s\n' "$power" | sed -n 's/.*Display Power: state=\([A-Z_]*\).*/\1/p' | head -n 1)
    if [ -n "$display_state" ]; then
        [ "$display_state" = OFF ] && echo off || echo "$display_state"
    elif printf '%s\n' "$power" | grep -q 'mWakefulness=Asleep'; then
        echo off
    else
        echo unknown
    fi
}
current_microamps() {
    # IBatteryPropertiesRegistrar.getProperty(BATTERY_PROPERTY_CURRENT_NOW).
    word=$(service call batteryproperties 1 i32 2 2>/dev/null | awk '$1 == "0x00000000:" && $2 == "00000000" && $3 == "00000000" && $4 == "00000001" { print $5; exit }')
    case "$word" in ''|*[!0-9a-fA-F]*) echo '?'; return;; esac
    [ "${#word}" -eq 8 ] || { echo '?'; return; }
    value=$((0x$word))
    if [ "$value" -ge 2147483648 ]; then value=$((value - 4294967296)); fi
    if [ "$value" -lt -20000000 ] || [ "$value" -gt 20000000 ]; then echo '?'; else echo "$value"; fi
}
battery_dump
printf 'ARMED %s %s\n' "$duration" "$interval"
armed_at=$(uptime_seconds)
while [ "$powered" = yes ]; do
    [ "$(( $(uptime_seconds) - armed_at ))" -lt "$unplug_timeout" ] || fail 'physical unplug timed out'
    sleep 1
    battery_dump
done
input keyevent 223 || fail 'could not turn the screen off'
sleep 5
start=$(uptime_seconds)
while :; do
    battery_dump
    [ "$powered" = no ] || fail 'power was reconnected during recording'
    display_state=$(screen_state)
    [ "$display_state" = off ] || fail "screen was not off ($display_state)"
    elapsed=$(( $(uptime_seconds) - start ))
    printf 'SAMPLE %s %s %s %s %s\n' "$elapsed" "$charge" "${level:-?}" "${temp:-?}" "$(current_microamps)"
    [ "$elapsed" -lt "$duration" ] || break
    sleep "$interval"
done
printf 'DONE\n'
'''


def battery_folder(name):
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,47}", name):
        raise BenchmarkError("Use a recording name with up to 48 letters, digits, hyphens, and underscores.")
    return f"{REMOTE}-{name}"


def battery_start(args, device):
    state = device.shell("dumpsys battery")
    if "UPDATES STOPPED" in state:
        raise BenchmarkError("Android battery service is already in simulation mode. Restore its real readings first.")
    if not re.search(r"(?m)^\s*(?:USB|AC) powered:\s*true\b", state):
        raise BenchmarkError("Start with a physical USB connection so the detached probe can detect unplugging.")
    if not re.search(r"(?m)^\s*Charge counter:\s*[1-9]\d*\s*$", state):
        raise BenchmarkError("This device did not expose a positive battery charge counter.")
    folder = battery_folder(args.name)
    device.shell(f"mkdir {shlex.quote(folder)}")
    remote_script = f"{folder}/probe.sh"
    remote_log = f"{folder}/probe.log"
    epoch = device.shell("date +%s").strip()
    if not epoch.isdecimal():
        raise BenchmarkError("Could not record the device clock before arming.")
    metadata = f"{epoch} {args.duration} {args.interval} {args.unplug_timeout}"
    device.shell(f"printf '%s\n' {shlex.quote(metadata)} > {shlex.quote(folder + '/probe.info')}")
    with tempfile.TemporaryDirectory(prefix="orion-bench-") as directory:
        script = Path(directory) / "probe.sh"
        script.write_text(BATTERY_SCRIPT, encoding="ascii", newline="\n")
        device.run("push", str(script), remote_script)
    setsid_help = device.shell("setsid --help 2>&1 || true")
    detach = ["setsid", "-d"] if re.search(r"(?m)^\s*-d\b", setsid_help) else ["setsid"] if "setsid" in setsid_help and "not found" not in setsid_help else []
    launch = shlex.join(["nohup", *detach, "sh", remote_script, str(args.interval), str(args.duration), str(args.unplug_timeout)])
    device.shell(f"{launch} </dev/null >{shlex.quote(remote_log)} 2>&1 &")
    for _ in range(8):
        time.sleep(.35)
        output = device.shell(f"cat {shlex.quote(remote_log)}")
        if output.startswith("ERROR"):
            raise BenchmarkError(output.strip())
        if output.startswith("ARMED"):
            break
    else:
        raise BenchmarkError("The detached battery probe did not confirm it was armed.")
    print(f"Recording {args.name!r} is armed. Physically unplug USB within {args.unplug_timeout} s.")
    print(f"The phone will turn its screen off. Leave it unplugged and asleep for at least {args.duration + 6} s, then reconnect USB and run battery-read.")


def parse_battery_log(raw):
    lines = raw.splitlines()
    errors = [line.removeprefix("ERROR ") for line in lines if line.startswith("ERROR ")]
    if errors:
        raise BenchmarkError(f"Battery recording is invalid: {errors[-1]}.")
    if not lines or not lines[0].startswith("ARMED ") or lines[-1] != "DONE":
        raise BenchmarkError("Battery recording has not finished. Wait for the full recording duration before reconnecting.")
    _, duration, interval = lines[0].split()
    samples = []
    for line in lines[1:-1]:
        row = re.fullmatch(r"SAMPLE (\d+) (\d+) (\d+|\?) (-?\d+|\?)(?: (-?\d+|\?))?", line)
        if row is None:
            raise BenchmarkError("The battery recording contains a malformed sample.")
        elapsed, charge, level, temperature, current = row.groups()
        samples.append({"elapsed_seconds": int(elapsed), "charge_uah": int(charge),
                        "level_percent": None if level == "?" else int(level),
                        "temperature_c": None if temperature == "?" else int(temperature) / 10,
                        "current_ua": None if current in (None, "?") else int(current)})
    if len(samples) < 2 or samples[0]["elapsed_seconds"] > int(interval) or samples[-1]["elapsed_seconds"] < int(duration):
        raise BenchmarkError("The battery recording did not span its configured measurement interval.")
    start, end = samples[0], samples[-1]
    observed = end["elapsed_seconds"] - start["elapsed_seconds"]
    consumed = start["charge_uah"] - end["charge_uah"]
    currents = [sample["current_ua"] for sample in samples if sample["current_ua"] is not None]
    median = statistics.median(currents) if len(currents) >= 3 else None
    return {"configured_duration_seconds": int(duration), "interval_seconds": int(interval),
            "observed_seconds": observed, "charge_delta_uah": consumed,
            "average_discharge_ma": round(consumed * 3.6 / observed, 2) if consumed > 0 and observed > 0 else None,
            "median_sample_discharge_ma": -median / 1000 if median is not None and median < 0 else None,
            "current_samples": len(currents),
            "method": "screen-off-samples",
            "samples": samples}


def battery_read(args, device):
    folder = battery_folder(args.name)
    raw = device.shell(f"cat {shlex.quote(folder + '/probe.log')}")
    result = {"kind": "orion-battery", "name": args.name, "serial": device.serial, "package": device.package}
    if args.history_fallback and not raw.rstrip().endswith("DONE") and not any(
            line.startswith("ERROR ") for line in raw.splitlines()):
        meta = device.shell(f"cat {shlex.quote(folder + '/probe.info')}").split()
        if len(meta) != 4 or not all(field.isdecimal() for field in meta):
            raise BenchmarkError("The battery recording has no valid clock metadata for history recovery.")
        if "UPDATES STOPPED" in device.shell("dumpsys battery"):
            raise BenchmarkError("Android battery service is in simulation mode.")
        history = device.shell("dumpsys batterystats -c --history", timeout=40)
        emit(result | parse_battery_history(history, *map(int, meta)), args.output)
    else:
        emit(result | parse_battery_log(raw), args.output)


def parse_battery_history(raw, armed_seconds, duration, interval, unplug_timeout):
    """Use only measured AOSP Bcc records within a witnessed unplugged, screen-off interval."""
    armed_ms = armed_seconds * 1000 - 1000
    last_unplug_ms = armed_ms + unplug_timeout * 1000 + 2000
    tolerance = max(15, interval) * 1000
    offset = 0
    wall_origin = None
    plugged = None
    screen_on = None
    screen_doze = False
    unplugged_at = None
    off_at = None
    points = []

    def completed(end_ms):
        if off_at is None or end_ms < off_at + duration * 1000 or len(points) < 2:
            return None
        target = off_at + duration * 1000
        first = points[0]
        last = min(points, key=lambda point: abs(point["time_ms"] - target))
        if first["time_ms"] - off_at > tolerance or abs(last["time_ms"] - target) > tolerance:
            return None
        seconds = (last["time_ms"] - first["time_ms"]) / 1000
        if seconds <= 0 or seconds < duration - 2 * tolerance / 1000:
            return None
        delta = first["charge_uah"] - last["charge_uah"]
        return {
            "method": "android-batterystats-history", "configured_duration_seconds": duration,
            "interval_seconds": interval, "observed_seconds": seconds, "charge_delta_uah": delta,
            "average_discharge_ma": round(delta * 3.6 / seconds, 2) if delta > 0 else None,
            "median_sample_discharge_ma": None, "current_samples": 0,
            "samples": [
                {"elapsed_seconds": round((point["time_ms"] - first["time_ms"]) / 1000, 3), "charge_uah": point["charge_uah"]}
                for point in points if point["time_ms"] <= last["time_ms"]
            ],
        }

    for row in csv.reader(raw.splitlines()):
        if len(row) < 3 or row[1] != "h":
            continue
        timing = re.fullmatch(r"(-?\d+)(?::(.*))?", row[2])
        if timing is None:
            continue
        offset += int(timing[1])
        marker = timing[2] or ""
        anchor = re.search(r"(?:^|:)TIME:\s*(\d{12,})", marker)
        if marker.startswith(("RESET", "START", "SHUTDOWN")):
            unplugged_at = off_at = None
            points.clear()
            plugged = screen_on = None
            screen_doze = False
            wall_origin = None
        if anchor:
            next_origin = int(anchor[1]) - offset
            if wall_origin is not None and abs(next_origin - wall_origin) > 2000:
                unplugged_at = off_at = None
                points.clear()
            wall_origin = next_origin
        if wall_origin is None:
            continue
        now = wall_origin + offset
        fields = set(row[3:])
        before_plugged = plugged
        if "+BP" in fields or any(field.startswith("Bp=") and field != "Bp=n" for field in fields):
            plugged = True
        if "-BP" in fields or "Bp=n" in fields:
            plugged = False
            if (before_plugged is True or "-BP" in fields) and armed_ms <= now <= last_unplug_ms:
                unplugged_at = now
                off_at = None
                points = []
        if "+S" in fields:
            screen_on = True
        if "-S" in fields:
            screen_on = False
        if "+Sd" in fields:
            screen_doze = True
        if "-Sd" in fields:
            screen_doze = False
        if unplugged_at is None:
            continue
        if plugged is True or screen_on is True or screen_doze:
            if off_at is not None:
                measurement = completed(now)
                if measurement:
                    return measurement
            if off_at is not None or plugged is True or now - unplugged_at > tolerance:
                unplugged_at = off_at = None
                points = []
            continue
        if plugged is False and screen_on is False:
            if off_at is None:
                off_at = now
            charge = next((match for field in fields if (match := re.fullmatch(r"Bcc=(\d+)", field))), None)
            if charge and int(charge[1]) > 0:
                # Android formats checkin Bcc in integer mAh, unlike dumpsys battery.
                points.append({"time_ms": now, "charge_uah": int(charge[1]) * 1000})
            measurement = completed(now)
            if measurement:
                return measurement
    raise BenchmarkError("Android history did not prove a matching unplugged, screen-off interval with charge measurements near both endpoints.")


def compare(args):
    def load(path, kind):
        report = json.loads(Path(path).read_text(encoding="utf-8"))
        if report.get("kind") != kind:
            raise BenchmarkError(f"Unexpected report type in {path}.")
        return report

    def pair(first, second):
        return {"before": first, "after": second, "change_percent":
                None if first is None or second is None or first == 0 else round((second - first) * 100 / first, 2)}

    def same_device(first, second):
        if (first["serial"], first["package"]) != (second["serial"], second["package"]):
            raise BenchmarkError("The before and after reports used different devices or packages.")

    old = load(args.before, "orion-speed-ram")
    new = load(args.after, "orion-speed-ram")
    same_device(old, new)
    if old["settle_seconds"] != new["settle_seconds"]:
        raise BenchmarkError("The before and after reports used different settle times.")
    emit_result = {
        "cold_ttid_median_ms": pair(old["cold_ttid_ms"]["median"], new["cold_ttid_ms"]["median"]),
        "app_pss_median_mib": pair(round(old["app_pss_kib"]["median"] / 1024, 2), round(new["app_pss_kib"]["median"] / 1024, 2)),
    }
    if "overview" in old and "overview" in new:
        original, updated = old["overview"], new["overview"]
        if original.get("windows") != updated.get("windows"):
            raise BenchmarkError("The switcher reports used different window counts.")
        if original["cycles"] != updated["cycles"]:
            raise BenchmarkError("The overview reports used different numbers of transitions.")
        emit_result["frame_p95_ms"] = pair(original["p95_ms"], updated["p95_ms"])
        emit_result["janky_frame_percent"] = pair(
            round(original["janky_frames"] * 100 / original["frames"], 2),
            round(updated["janky_frames"] * 100 / updated["frames"], 2))
    if bool(args.before_battery) != bool(args.after_battery):
        raise BenchmarkError("Provide both battery reports to compare discharge.")
    if args.before_battery:
        old_battery = load(args.before_battery, "orion-battery")
        new_battery = load(args.after_battery, "orion-battery")
        same_device(old, old_battery)
        same_device(old, new_battery)
        if (old_battery["configured_duration_seconds"], old_battery["interval_seconds"]) != (new_battery["configured_duration_seconds"], new_battery["interval_seconds"]):
            raise BenchmarkError("The battery reports used different durations or sampling intervals.")
        if old_battery.get("method") != new_battery.get("method"):
            raise BenchmarkError("The battery reports used different measurement methods.")
        emit_result["device_average_discharge_ma"] = pair(old_battery["average_discharge_ma"], new_battery["average_discharge_ma"])
        emit_result["device_median_sample_discharge_ma"] = pair(old_battery.get("median_sample_discharge_ma"), new_battery.get("median_sample_discharge_ma"))
    emit(emit_result, args.output)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial")
    parser.add_argument("--package", default=APP)
    commands = parser.add_subparsers(dest="action", required=True)
    speed = commands.add_parser("measure", help="measure cold first draw and app process memory")
    speed.add_argument("--component")
    speed.add_argument("--cold-runs", type=int, default=5)
    speed.add_argument("--settle", type=float, default=3)
    speed.add_argument("--pss-samples", type=int, default=3)
    speed.add_argument("--overview-cycles", type=int, default=0)
    speed.add_argument("--allow-unverified-state", action="store_true")
    speed.add_argument("--output")
    start = commands.add_parser("battery-start", help="arm a detached real screen-off battery recording")
    start.add_argument("--name", required=True)
    start.add_argument("--duration", type=int, default=1800)
    start.add_argument("--interval", type=int, default=15)
    start.add_argument("--unplug-timeout", type=int, default=180)
    read = commands.add_parser("battery-read", help="validate and retrieve a completed recording")
    read.add_argument("--name", required=True)
    read.add_argument("--history-fallback", action="store_true")
    read.add_argument("--output")
    comparison = commands.add_parser("compare", help="compare identical before and after workloads")
    comparison.add_argument("before")
    comparison.add_argument("after")
    comparison.add_argument("--before-battery")
    comparison.add_argument("--after-battery")
    comparison.add_argument("--output")
    args = parser.parse_args()
    try:
        if args.action == "compare":
            compare(args)
            return
        if not re.fullmatch(r"[A-Za-z][\w]*(?:\.[A-Za-z][\w]*)+", args.package, flags=re.ASCII):
            raise BenchmarkError("Invalid Android package name.")
        if args.action == "measure" and (args.cold_runs < 1 or args.pss_samples < 1 or args.settle < 0 or args.overview_cycles < 0):
            raise BenchmarkError("Provide positive launch and memory sample counts and nonnegative settle and transition values.")
        if args.action == "battery-start" and (args.interval < 2 or args.duration < args.interval or args.unplug_timeout < 5):
            raise BenchmarkError("Use a sampling interval of at least 2 seconds, a duration at least as long, and an unplug timeout of at least 5 seconds.")
        device = Device(args)
        {"measure": measure, "battery-start": battery_start, "battery-read": battery_read}[args.action](args, device)
    except (BenchmarkError, OSError, subprocess.TimeoutExpired, json.JSONDecodeError, KeyError) as error:
        print(f"Benchmark failed: {error}", file=sys.stderr)
        raise SystemExit(1) from None


if __name__ == "__main__":
    main()
