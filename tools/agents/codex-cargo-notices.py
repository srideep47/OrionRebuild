"""Package attribution from the exact Cargo artifacts reported by the Codex release build."""

import hashlib
import json
from pathlib import Path
import re
import sys
import tomllib
import zipfile


NOTICE = re.compile(r"^(?:licen[sc]es?|copying|copyright|notice|unlicense|third[-_ ]party[-_ ]notices?)(?:$|[._-])", re.I)


def source_root(directory, workspace):
    if directory.is_relative_to(workspace):
        return workspace
    # Cargo extracts each crates.io package into a separate versioned directory.
    if (directory / ".cargo_vcs_info.json").is_file() or "registry" in directory.parts:
        return directory
    for path in (directory, *directory.parents):
        if (path / ".git").exists():
            return path
    return directory


def collect(package_id, manifest, workspace):
    package = tomllib.loads(manifest.read_text(encoding="utf-8"))["package"]
    directory = manifest.parent
    root = source_root(directory, workspace)
    attributes = {k: package.get(k) for k in ("version", "license", "license-file")}
    texts = set()
    for parent in (directory, *directory.parents):
        if not parent.is_relative_to(root):
            break
        if parent != directory and (parent / "Cargo.toml").is_file():
            inherited = tomllib.loads((parent / "Cargo.toml").read_text(encoding="utf-8")).get("workspace", {}).get("package", {})
            for key in attributes:
                if isinstance(attributes[key], dict) and key in inherited:
                    attributes[key] = inherited[key]
                    if key == "license-file":
                        texts.add(parent / inherited[key])
        for item in parent.iterdir():
            if NOTICE.match(item.name):
                if item.is_file():
                    texts.add(item)
                elif item.is_dir() and item.name.lower() in ("licenses", "licences"):
                    texts.update(p for p in item.rglob("*") if p.is_file())
    if isinstance(package.get("license-file"), str):
        texts.add(directory / package["license-file"])
    texts = sorted({p.resolve() for p in texts if p.is_file() and p.resolve().is_relative_to(root)})
    origin = package_id.split("#")[0]
    row = dict(name=package["name"], version=attributes["version"], license=attributes["license"],
               source="workspace" if origin.startswith("path+") else package_id, files={})
    return row, {p.relative_to(root).as_posix(): p for p in texts}


def main(workspace, output):
    packages = {}
    binaries = set()
    success = False
    for line in sys.stdin:
        message = json.loads(line)
        if message["reason"] == "compiler-artifact":
            packages[message["package_id"]] = Path(message["manifest_path"]).resolve()
            if message.get("executable") and "bin" in message["target"]["kind"]:
                binaries.add(message["target"]["name"])
        elif message["reason"] == "build-finished":
            success = message["success"]
    if not success or not {"codex", "codex-code-mode-host", "bwrap"}.issubset(binaries):
        raise SystemExit("Cargo did not report all three completed Codex executables")
    index = []
    saved = set()
    with zipfile.ZipFile(output, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        for package_id, manifest in sorted(packages.items()):
            row, paths = collect(package_id, manifest, workspace)
            for name, path in paths.items():
                data = path.read_bytes()
                entry = "texts/" + hashlib.sha256(data).hexdigest()
                if entry not in saved:
                    archive.writestr(entry, data)
                    saved.add(entry)
                row["files"][name] = entry
            index.append(row)
        archive.writestr("INDEX.json", json.dumps(index, indent=2, sort_keys=True))
    print(f"Collected Cargo notices for {len(index)} packages", file=sys.stderr)


if __name__ == "__main__":
    main(Path(sys.argv[1]).resolve(), Path(sys.argv[2]))
