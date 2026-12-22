"""Create, verify, or stage a compact Orion build's versioned runtime pack."""

from argparse import ArgumentParser
from hashlib import sha256
import json
from pathlib import Path, PurePosixPath
import shlex
import shutil
import subprocess
from tempfile import NamedTemporaryFile
import uuid
from zipfile import BadZipFile, ZIP_STORED, ZipFile


ROOT = Path(__file__).resolve().parents[1]
VERSION = 1
APP = "com.legion.orion.rebuild"
PACK_FOLDERS = {"android-kit": "toolchain", "vm": "vm"}
DEVICE_ROOT = PurePosixPath(f"files/runtime-packs/v{VERSION}")
BUFFER_SIZE = 1024 * 1024


def locked_assets(kind):
    folder = PACK_FOLDERS[kind]
    assets = {}
    lock = ROOT / "tools/runtime_assets.sha256"
    for line in lock.read_text(encoding="utf-8").splitlines():
        if not line.strip():
            continue
        expected, path = line.split(maxsplit=1)
        asset = path.split("/assets/", 1)[1]
        if asset.startswith(f"{folder}/"):
            assets[asset] = (expected, ROOT / path)
    if not assets:
        raise ValueError(f"The lock has no assets for {kind}.")
    return assets


def manifest_for(kind, assets):
    return {"kind": kind, "version": VERSION, "sha256": {name: asset[0] for name, asset in assets.items()}}


def verify_stream(stream, expected, name, output=None):
    digest = sha256()
    for block in iter(lambda: stream.read(BUFFER_SIZE), b""):
        digest.update(block)
        if output is not None:
            output.write(block)
    if digest.hexdigest() != expected:
        raise ValueError(f"SHA-256 mismatch for {name}.")


def create_pack(kind, destination):
    assets = locked_assets(kind)
    destination.parent.mkdir(parents=True, exist_ok=True)
    with NamedTemporaryFile(dir=destination.parent, prefix=".orion-pack-", delete=False) as staged:
        stage_path = Path(staged.name)
        try:
            with ZipFile(staged, "w", compression=ZIP_STORED) as archive:
                archive.writestr("manifest.json", json.dumps(manifest_for(kind, assets), sort_keys=True))
                for name, (expected, path) in assets.items():
                    with path.open("rb") as source, archive.open(name, "w") as output:
                        verify_stream(source, expected, name, output)
        except BaseException:
            staged.close()
            stage_path.unlink(missing_ok=True)
            raise
    try:
        stage_path.replace(destination)
    finally:
        stage_path.unlink(missing_ok=True)


def verify_pack(archive):
    if archive.getinfo("manifest.json").file_size > 4096:
        raise ValueError("Invalid runtime pack manifest size.")
    manifest = json.loads(archive.read("manifest.json"))
    if not isinstance(manifest, dict) or not isinstance(manifest.get("kind"), str):
        raise ValueError("Invalid runtime pack manifest.")
    kind = manifest["kind"]
    if kind not in PACK_FOLDERS:
        raise ValueError("Unknown runtime pack kind.")
    assets = locked_assets(kind)
    if manifest != manifest_for(kind, assets) or sorted(archive.namelist()) != sorted(["manifest.json", *assets]):
        raise ValueError(f"Pack does not match Orion’s {kind} v{VERSION} lock.")
    for name, (expected, _) in assets.items():
        if archive.getinfo(name).compress_type != ZIP_STORED:
            raise ValueError(f"Unexpected ZIP compression for {name}.")
        with archive.open(name) as source:
            verify_stream(source, expected, name)
    return kind, assets


def android_command(adb, words, *, capture=False):
    proc = subprocess.run(adb + ["shell", "-T", shlex.join(["run-as", APP, *words])],
                          check=True, capture_output=capture, text=True)
    return proc.stdout


def stage_pack(archive, kind, assets, serial):
    adb = ["adb", "-s", serial] if serial else ["adb"]
    staging = DEVICE_ROOT / f".incoming-{uuid.uuid4().hex}"
    destination = DEVICE_ROOT / PACK_FOLDERS[kind]
    names = [PurePosixPath(asset).name for asset in assets]
    android_command(adb, ["mkdir", "-p", str(DEVICE_ROOT)])
    android_command(adb, ["mkdir", str(staging)])
    try:
        for name, (expected, _) in assets.items():
            target = staging / PurePosixPath(name).name
            print(f"Staging {name}", flush=True)
            transfer = shlex.join(["run-as", APP, "sh", "-c", f"cat > {shlex.quote(str(target))}"])
            with archive.open(name) as source, subprocess.Popen(adb + ["shell", "-T", transfer], stdin=subprocess.PIPE) as proc:
                with proc.stdin as output:
                    shutil.copyfileobj(source, output, BUFFER_SIZE)
                if proc.wait():
                    raise ValueError(f"ADB transfer failed for {name}.")
            actual = android_command(adb, ["sha256sum", str(target)], capture=True).split(maxsplit=1)
            if not actual or actual[0] != expected:
                raise ValueError(f"Device SHA-256 mismatch for {name}.")

        # New packs are published in one rename. Existing packs keep their previous files until
        # each checked replacement is published, so a retry cannot leave a partially written blob.
        moves = [shlex.join(["mv", "-f", str(staging / name), str(destination / name)]) for name in names]
        command = f"if [ -d {shlex.quote(str(destination))} ]; then {' && '.join(moves)}; "
        command += f"else {shlex.join(['mv', str(staging), str(destination)])}; fi"
        android_command(adb, ["sh", "-c", command])
    finally:
        # Only clean files from this invocation's unique staging directory.
        cleanup = shlex.join(["rm", "-f", *[str(staging / name) for name in names]])
        cleanup += f" && if [ -d {shlex.quote(str(staging))} ]; then {shlex.join(['rmdir', str(staging)])}; fi"
        try:
            android_command(adb, ["sh", "-c", cleanup])
        except subprocess.CalledProcessError:
            print("Could not remove temporary pack transfer files. The next transfer uses a new directory.", flush=True)


def main():
    parser = ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    create = commands.add_parser("create", help="package the matching assets from this checkout")
    create.add_argument("kind", choices=PACK_FOLDERS)
    create.add_argument("pack", type=Path)
    verify = commands.add_parser("verify", help="check a pack against this checkout’s lock")
    verify.add_argument("pack", type=Path)
    stage = commands.add_parser("stage", help="verify and stage a pack into a debuggable Orion installation")
    stage.add_argument("pack", type=Path)
    stage.add_argument("--serial", help="ADB device serial when multiple devices are connected")
    args = parser.parse_args()
    try:
        if args.command == "create":
            create_pack(args.kind, args.pack)
            print(f"Created {args.kind} pack v{VERSION} at {args.pack}")
        else:
            with ZipFile(args.pack) as archive:
                kind, assets = verify_pack(archive)
                if args.command == "stage":
                    stage_pack(archive, kind, assets, args.serial)
            print(f"{'Staged' if args.command == 'stage' else 'Verified'} {kind} pack v{VERSION}")
    except (BadZipFile, OSError, ValueError, KeyError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"Runtime pack operation failed. {error}\n")


if __name__ == "__main__":
    main()
