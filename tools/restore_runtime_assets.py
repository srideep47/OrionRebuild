"""Restore Orion's build-time runtime assets from a matching local APK."""

from argparse import ArgumentParser
from hashlib import sha256
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import BadZipFile, ZipFile


TOOLS = Path(__file__).resolve().parent


def restore(apk_path, project_root, compact=False):
    manifest = (TOOLS / "runtime_assets.sha256").read_text(encoding="utf-8")
    assets = [line.split(maxsplit=1) for line in manifest.splitlines() if line.strip()]
    if compact:
        assets = [entry for entry in assets if "/assets/linux/" in entry[1]]
        if not assets:
            raise ValueError("No Linux assets in the runtime manifest.")

    with ZipFile(apk_path) as apk:
        project_root.mkdir(parents=True, exist_ok=True)
        with TemporaryDirectory(prefix=".runtime-assets-", dir=project_root) as work:
            staging = Path(work)
            for expected, source_path in assets:
                apk_entry = "assets/" + source_path.split("/assets/", 1)[1]
                try:
                    source = apk.open(apk_entry)
                except KeyError as error:
                    raise ValueError(f"APK is missing {apk_entry}") from error

                staged = staging / source_path
                digest = sha256()
                with source:
                    staged.parent.mkdir(parents=True, exist_ok=True)
                    with staged.open("wb") as output:
                        for block in iter(lambda: source.read(1024 * 1024), b""):
                            digest.update(block)
                            output.write(block)
                if digest.hexdigest() != expected:
                    raise ValueError(f"SHA-256 mismatch for {apk_entry}")

            for _, source_path in assets:
                destination = project_root / source_path
                destination.parent.mkdir(parents=True, exist_ok=True)
                (staging / source_path).replace(destination)

    return len(assets)


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path, help="path to a matching local Orion Rebuild APK")
    parser.add_argument("--compact", action="store_true", help="restore only Ubuntu and PRoot")
    parser.add_argument("--project-root", type=Path, default=TOOLS.parent, help="checkout to populate")
    args = parser.parse_args()

    try:
        restored = restore(args.apk, args.project_root, args.compact)
    except (BadZipFile, OSError, ValueError) as error:
        parser.exit(1, f"Could not restore runtime assets: {error}\n")
    print(f"Restored {restored} runtime assets to {args.project_root.resolve()}")


if __name__ == "__main__":
    main()
