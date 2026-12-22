"""Compare repeated opens of the isolated minified grid. Install app-benchmark.apk first."""
import argparse
import math
import json
from pathlib import Path
import re
import subprocess as sp
import time

parser = argparse.ArgumentParser()
parser.add_argument("--serial", required=True)
parser.add_argument("--output", type=Path, required=True)
parser.add_argument("--modes", nargs="+", choices=["cold", "reuse", "retained", "texture"], default=["cold", "reuse", "retained"])
parser.add_argument("--windows", nargs="+", type=int, default=[16, 1, 33])
args = parser.parse_args()
pkg = "com.legion.orion.rebuild.benchmark"


def shell(*cmd):
    return sp.check_output(["adb", "-s", args.serial, "shell", *cmd], text=True)


def wait_for(pid, event):
    start = time.monotonic()
    while time.monotonic() - start < 16:
        logs = shell("logcat", "-d", "--pid", pid, "-s", "OrionGridQA:I")
        if re.search(r"OrionGridQA\s*:\s*" + event, logs):
            return
        time.sleep(.20)
    raise RuntimeError("Missing activity event " + event)


def stage_metrics(raw):
    frames = []
    for block in raw.split("---PROFILEDATA---")[1::2]:
        lines = block.strip().splitlines()
        if len(lines) < 2:
            continue
        for line in lines[1:]:
            values = line.strip(",").split(",")
            if not all(v.removeprefix("-").isdigit() for v in values):
                continue
            frame = dict(zip(lines[0].split(","), map(int, values)))
            # This Redmi reports flag 32 for every frame of some runs. Restricting the
            # sample to flags == 0 can omit every slow frame. Keep timed rows and report flags.
            if frame.get("IntendedVsync", 0) > 0:
                frames.append(frame)
    result = {"timed_rows": len(frames), "flagged_rows": sum(bool(f.get("Flags")) for f in frames)}
    for stage, start, end in (
        ("layout", "PerformTraversalsStart", "DrawStart"),
        ("draw", "DrawStart", "SyncQueued"),
        ("commands", "IssueDrawCommandsStart", "SwapBuffers"),
        ("total", "IntendedVsync", "FrameCompleted"),
    ):
        times = sorted((f[end] - f[start]) / 1e6 for f in frames if start in f and end in f and
                       0 < f[start] <= f[end] < f[start] + 10**10)
        if times:
            result[stage + "_p95_ms"] = round(times[math.ceil(.95 * len(times)) - 1], 2)
    return result


def run(count, mode):
    response = shell("am", "start", "-S", "-W", "-n", pkg + "/com.legion.orion.rebuild.OverviewBenchmarkActivity",
                     "--ei", "windows", str(count), "--ez", "reuse", str(mode == "reuse").lower(),
                     "--ez", "retained", str(mode == "retained").lower(),
                     "--ez", "texture", str(mode == "texture").lower())
    if "Status: ok" not in response:
        raise RuntimeError(response)
    pid = shell("pidof", pkg).strip()
    if not pid.isdigit():
        raise RuntimeError("Expected one benchmark process")
    wait_for(pid, "warm")
    shell("dumpsys", "gfxinfo", pkg, "reset")
    wait_for(pid, "done")
    raw = shell("dumpsys", "gfxinfo", pkg, "framestats")
    if pid != shell("pidof", pkg).strip():
        raise RuntimeError("Activity process changed during measurement")
    row = {"windows": count, "mode": mode, **stage_metrics(raw)}
    memory = shell("dumpsys", "meminfo", pkg)
    pss = re.search(r"TOTAL PSS:\s*(\d+)", memory)
    if pss:
        row["pss_mib"] = round(int(pss.group(1)) / 1024, 1)
    for key, prefix in [("frames", "Total frames rendered"), ("janky", "Janky frames"),
                        ("p50", "50th percentile"), ("p95", "95th percentile"), ("gpu95", "95th gpu percentile")]:
        row[key] = int(re.search(prefix + r": (\d+)", raw).group(1))
    if pkg not in shell("dumpsys", "window", "|", "grep", "mCurrentFocus"):
        raise RuntimeError("The benchmark lost foreground focus. Discard this run.")
    if row["frames"] < 15:
        raise RuntimeError("Too few frames. Keep the device awake and in the foreground.")
    return row


rows = []
try:
    for windows in args.windows:
        for mode in args.modes:
            row = run(windows, mode)
            print(row, flush=True)
            rows.append(row)
            args.output.write_text(json.dumps(rows, indent=2), encoding="utf-8")
finally:
    shell("am", "force-stop", pkg)
