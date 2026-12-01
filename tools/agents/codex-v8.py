"""Prepare the two upstream V8 artifacts and the exact Rust binding source from Cargo.lock."""

import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tarfile
import tempfile
import tomllib
from urllib.parse import urlsplit


def main(source: Path, cache: Path) -> None:
    os.environ["CODEX_REPO_ROOT"] = str(source)
    sys.path.insert(0, str(source / "scripts"))
    from codex_package.targets import TARGET_SPECS
    from codex_package.v8 import fetch_codex_v8_artifacts

    target = "aarch64-unknown-linux-gnu"
    fetch_codex_v8_artifacts(TARGET_SPECS[target], cache_root=cache)
    lock = tomllib.loads((source / "codex-rs" / "Cargo.lock").read_text())
    crate, = (p for p in lock["package"] if p["name"] == "v8")
    url = urlsplit(crate["source"].removeprefix("git+"))
    repo = url._replace(fragment="", query="").geturl()
    rev = url.fragment
    if repo != "https://github.com/openai-oss-forks/rusty_v8.git" or len(rev) != 40:
        raise ValueError(f"Unexpected V8 source in Cargo.lock: {crate['source']}")
    if rev != "90a65f887a0c0f048f3784afbcb320b373c8a2e0":
        raise ValueError("Refresh the V8 engine notices for the new rusty_v8 Git revision.")
    vendor = cache / "vendor"
    vendor.mkdir(parents=True, exist_ok=True)
    crate_dir = vendor / "v8"
    if not (crate_dir / ".cargo-checksum.json").is_file():
        with tempfile.TemporaryDirectory(dir=cache) as temp:
            checkout = Path(temp) / "checkout"
            subprocess.run(["git", "init", "-q", str(checkout)], check=True)
            subprocess.run(["git", "-C", str(checkout), "fetch", "--no-recurse-submodules", "--depth=1", repo, rev], check=True)
            actual = subprocess.check_output(["git", "-C", str(checkout), "rev-parse", "FETCH_HEAD"], text=True).strip()
            if actual != rev:
                raise ValueError("Fetched V8 source differs from Cargo.lock")
            exported = Path(temp) / "crate"
            exported.mkdir()
            with tempfile.TemporaryFile() as archive:
                subprocess.run(["git", "-C", str(checkout), "archive", rev], stdout=archive, check=True)
                archive.seek(0)
                with tarfile.open(fileobj=archive) as files:
                    files.extractall(exported, filter="data")
            files = {
                p.relative_to(exported).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest()
                for p in exported.rglob("*") if p.is_file()
            }
            (exported / ".cargo-checksum.json").write_text(json.dumps({"files": files, "package": None}))
            try:
                exported.rename(crate_dir)
            except OSError:
                # Another invocation may have published the full, checked tree first.
                if not (crate_dir / ".cargo-checksum.json").is_file():
                    raise
    key = crate["source"].split("#", 1)[0]
    toml = f"""[source.{json.dumps(key)}]
git = {json.dumps(repo)}
rev = {json.dumps(rev)}
replace-with = "orion-pinned-v8"
[source.orion-pinned-v8]
directory = {json.dumps(str(vendor))}
"""
    with tempfile.NamedTemporaryFile("w", dir=cache, delete=False) as config:
        config.write(toml)
    os.replace(config.name, cache / "cargo-source.toml")


if __name__ == "__main__":
    main(Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve())
