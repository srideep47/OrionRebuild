"""Refresh the bundled Ubuntu image from a clean, tested Orion device runtime."""
from argparse import ArgumentParser
import os
from pathlib import Path
import subprocess
import tarfile

EXCLUDED = (
    "root", "home", "tmp", "run", "dev", "proc", "sys", "data", "workspace", "workspaces",
    "var/cache/apt/archives", "var/lib/apt/lists", "var/lib/dpkg/lock",
    "var/lib/dpkg/lock-frontend", "var/log", "etc/resolv.conf",
)
PACKAGE = "com.legion.orion.rebuild"
ROOT = "files/linux-v1/ubuntu"


def installed_packages(status):
    packages = {}
    for paragraph in status.split("\n\n"):
        fields = dict(line.split(": ", 1) for line in paragraph.splitlines()
                      if ": " in line and not line[0].isspace())
        if "Package" in fields:
            packages[fields["Package"]] = fields.get("Status")
    return packages


def snapshot(serial, output):
    device = ["adb", "-s", serial]
    adb = device + ["shell", "-T", "run-as", PACKAGE]
    status = subprocess.check_output(adb + ["cat", ROOT + "/var/lib/dpkg/status"], encoding="utf-8")
    packages = installed_packages(status)
    for package in ("git", "perl", "make"):
        if packages.get(package) != "install ok installed":
            raise RuntimeError(f"Configure {package} before refreshing the image.")

    temp = output.with_name(f".{output.name}.{os.getpid()}.pending")
    guest_archive = f"/tmp/orion-ubuntu-{os.getpid()}.tar"
    device_archive = ROOT + guest_archive
    runtime = "/data/data/" + PACKAGE + "/files/linux-v1"
    command = adb + [
        "/system/bin/env", "LD_LIBRARY_PATH=" + runtime + "/lib",
        "PROOT_LOADER=" + runtime + "/loader",
        "PROOT_LOADER_32=" + runtime + "/loader32",
        "PROOT_TMP_DIR=" + runtime + "/tmp",
        runtime + "/proot", "--kill-on-exit", "-0", "-r", runtime + "/ubuntu", "-w", "/",
        "/usr/bin/tar", "-cf", guest_archive,
    ]
    command += ["--exclude=./" + path for path in EXCLUDED]
    process = None
    try:
        subprocess.run(command + ["."], check=True)
        process = subprocess.Popen(
            device + ["exec-out", "run-as", PACKAGE, "cat", device_archive],
            stdout=subprocess.PIPE,
        )
        with tarfile.open(fileobj=process.stdout, mode="r|") as source:
            with tarfile.open(str(temp), mode="w|gz", compresslevel=3) as target:
                for entry in source:
                    name = entry.name.removeprefix("./").rstrip("/")
                    if not name or name == "." or any(name == path or name.startswith(path + "/") for path in EXCLUDED):
                        continue
                    if name.startswith("var/lib/dpkg/updates/") and entry.isfile():
                        raise RuntimeError("The runtime has unfinished dpkg operations.")
                    if entry.isfile() or entry.isdir() or entry.issym() or entry.islnk():
                        entry.name = name
                        contents = source.extractfile(entry) if entry.isfile() else None
                        target.addfile(entry, contents)
        if process.wait() != 0:
            raise RuntimeError("ADB could not read the runtime image.")
        temp.replace(output)
    finally:
        if process is not None and process.poll() is None:
            process.kill()
            process.wait()
        temp.unlink(missing_ok=True)
        subprocess.run(adb + ["rm", "-f", device_archive], check=False)


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("output", type=Path)
    arguments = parser.parse_args()
    snapshot(arguments.serial, arguments.output)
