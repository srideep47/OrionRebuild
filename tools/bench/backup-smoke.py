"""Run after installing the matching full debug APK. Android SDK 35, Java 17."""
import argparse
import os
from pathlib import Path
import subprocess as sp
import tempfile

root = Path(__file__).resolve().parents[2]
parser = argparse.ArgumentParser()
parser.add_argument("--serial", required=True)
args = parser.parse_args()
adb = ["adb", "-s", args.serial]
sdk = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or
           Path.home() / "AppData/Local/Android/Sdk")
d8 = sdk / "build-tools/35.0.0" / ("d8.bat" if os.name == "nt" else "d8")
cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1"
stdlib = next(cache.glob("org.jetbrains.kotlin/kotlin-stdlib/2.1.20/*/kotlin-stdlib-2.1.20.jar"))
classes = root / "app/build/tmp/kotlin-classes/debug"
package = "com.legion.orion.rebuild"
apk = sp.check_output(adb + ["shell", "pm", "path", package], text=True).strip().removeprefix("package:")
if not apk.startswith("/data/app/") or not apk.endswith("/base.apk") or "\n" in apk:
    raise SystemExit("Install the single debug APK first.")
with tempfile.TemporaryDirectory() as temp:
    dest = Path(temp) / "probe.jar"
    sp.run(["javac", "-cp", os.pathsep.join(map(str, [classes, stdlib])), "-d", temp,
            root / "tools/bench/BackupSmoke.java"], check=True)
    sp.run([d8, "--min-api", "28", "--lib", sdk / "platforms/android-35/android.jar",
            "--classpath", stdlib, "--output", dest, Path(temp) / "BackupSmoke.class"], check=True)
    stage = sp.check_output(adb + ["shell", "mktemp -d /data/local/tmp/orion-backup.XXXXXXXX"], text=True).strip()
    if not stage.startswith("/data/local/tmp/orion-backup.") or not stage.split(".")[-1].isalnum():
        raise RuntimeError("Invalid staging folder")
    probe = stage + "/probe.jar"
    try:
        sp.run(adb + ["push", dest, probe], check=True)
        sp.run(adb + ["shell", f"chmod 400 {probe} && CLASSPATH={probe}:{apk} app_process /system/bin BackupSmoke {stage}"], check=True)
    finally:
        sp.run(adb + ["shell", "rm", "-f", probe])
        sp.run(adb + ["shell", "rmdir", stage])
