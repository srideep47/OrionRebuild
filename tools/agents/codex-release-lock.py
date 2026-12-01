"""Adjust only release-tag workspace versions in an exported copy of Codex 0.172.0."""

from pathlib import Path
import re
import sys
import tomllib


def fix_release_lock(path: Path) -> None:
    original = path.read_text()
    sections = original.split("[[package]]")
    changes = 0
    for index in range(1, len(sections)):
        text = sections[index]
        package = tomllib.loads("[[package]]" + text)["package"][0]
        if "source" in package or package["version"] != "0.0.0":
            continue
        sections[index], count = re.subn(r'(?m)^version = "0\.0\.0"$', 'version = "0.172.0"', text, count=1)
        changes += count
    if changes != 174:
        raise ValueError(f"Expected 174 local package versions in the pinned release lock, found {changes}")
    path.write_text("[[package]]".join(sections))


if __name__ == "__main__":
    fix_release_lock(Path(sys.argv[1]))
