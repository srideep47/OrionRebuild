"""Apply the Orion job transport to the pinned Android Blender checkout."""

import argparse
import hashlib
import subprocess
import tempfile
from pathlib import Path
import shutil


_HERE = Path(__file__).resolve().parent
_PROVIDER = """        <provider
            android:name="org.blender.blender.OrionBridgeProvider"
            android:authorities="com.legion.orion.blender.orion"
            android:exported="true"
            android:permission="com.legion.orion.permission.BLENDER_BRIDGE"
            android:grantUriPermissions="false" />

"""
_EXTRACT_ENV = '            Os.setenv("BLENDER_ANDROID_EXTRACT_DIR", extractDir.getAbsolutePath(), true);\n'
_SETUP = """            File bridge = new File(getFilesDir(), "orion-bridge");
            Os.setenv("ORION_BLENDER_BRIDGE_DIR", bridge.getAbsolutePath(), true);
"""
_ALL_FILES_PERMISSION = """    <!-- Lets the Blender file browser open and save .blend files anywhere in shared storage. -->
    <uses-permission android:name="android.permission.MANAGE_EXTERNAL_STORAGE" />
"""


def _replace(text, old, new):
    if new and new in text:
        return text
    if text.count(old) != 1:
        raise ValueError("Pinned Android source changed around: " + old.splitlines()[0])
    return text.replace(old, new, 1)


def _apply_manifest(path):
    updated = path.read_text(encoding="utf-8")
    activity = '        <activity android:name="org.blender.blender.BlenderActivity"'
    updated = _replace(updated, activity, _PROVIDER + activity)
    updated = _replace(updated, 'android:allowBackup="true"', 'android:allowBackup="false"')
    if "android.permission.MANAGE_EXTERNAL_STORAGE" in updated:
        updated = _replace(updated, _ALL_FILES_PERMISSION, "")
    return updated


def _apply_activity(path):
    updated = path.read_text(encoding="utf-8")
    updated = _replace(updated, _EXTRACT_ENV, _EXTRACT_ENV + _SETUP)
    if 'getStringExtra("args")' in updated:
        header = "    protected String[] getArguments() {\n"
        start = updated.index(header) + len(header)
        end = updated.index("\n    }", start)
        safe_arguments = "        return startupBlendFile == null ? new String[0] : new String[] {startupBlendFile};"
        updated = updated[:start] + safe_arguments + updated[end:]
        for name in ("ArrayList", "Collections", "List"):
            updated = _replace(updated, f"import java.util.{name};\n", "")
    call = "        requestAllFilesAccessIfNeeded();\n"
    if call in updated:
        updated = _replace(updated, call, "")
        method = updated.index("\n    private void requestAllFilesAccessIfNeeded()")
        end = updated.index("\n    }", method) + len("\n    }")
        updated = updated[:method] + updated[end:]
        updated = _replace(updated, "import android.provider.Settings;\n", "")
    return updated


_TILE_SHADER = Path("source/blender/draw/engines/eevee/shaders/eevee_shadow_tilemap_finalize.bsl.hh")
_TILE_ORIGINAL = "93b8e59c3b447c23f396f6f99786554bbcf38c6ee4bf75d182e1fa1671ba1547"
_TILE_MOBILE = "bd58cda174bec0791ea4152e10e87d21f45b477c95d93d9d95ddbf0d65f4d679"


def apply_mobile_tiles(source):
    """Use 256 threads to cover the same 32x32 map. Refuse unknown Blender revisions."""
    shader = source / _TILE_SHADER
    original = shader.read_text(encoding="utf-8").encode()
    digest = hashlib.sha256(original).hexdigest()
    if digest == _TILE_MOBILE:
        return
    if digest != _TILE_ORIGINAL:
        raise ValueError(f"Unrecognized shadow shader {digest} in {shader}")
    # Stage separately so git cannot modify the checkout or its index on a bad patch.
    with tempfile.TemporaryDirectory() as directory:
        staged = Path(directory) / _TILE_SHADER
        staged.parent.mkdir(parents=True)
        staged.write_bytes(original)
        subprocess.run(["git", "apply", str(_HERE / "eevee-mobile-tiles.patch")],
                       cwd=directory, check=True)
        updated = staged.read_text(encoding="utf-8").encode()
        if hashlib.sha256(updated).hexdigest() != _TILE_MOBILE:
            raise ValueError("Unexpected mobile shadow shader output")
    shader.write_bytes(updated)


def apply(source):
    android = source / "release" / "android" / "app" / "src" / "main"
    java = android / "java" / "org" / "blender" / "blender"
    manifest = android / "AndroidManifest.xml"
    activity = java / "BlenderActivity.java"
    manifest_text = _apply_manifest(manifest)
    activity_text = _apply_activity(activity)
    manifest.write_text(manifest_text, encoding="utf-8", newline="\n")
    activity.write_text(activity_text, encoding="utf-8", newline="\n")
    shutil.copyfile(
        _HERE / "java" / "org" / "blender" / "blender" / "OrionBridgeProvider.java",
        java / "OrionBridgeProvider.java",
    )
    shutil.copyfile(
        _HERE / "scripts" / "startup" / "orion_bridge.py",
        source / "scripts" / "startup" / "orion_bridge.py",
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path, help="Checkout of the pinned Android Blender source")
    parser.add_argument("--mobile-tiles", action="store_true",
                        help="Apply the EEVEE shadow fix tested on Adreno 830 and Mali-G615 MC2")
    args = parser.parse_args()
    if args.mobile_tiles:
        apply_mobile_tiles(args.source)
    apply(args.source)
