"""Service the paired Orion process while Blender's Android editor is open."""

import contextlib
import io
import json
import os
from pathlib import Path
import re
import traceback

import bpy


_JOB_ID = re.compile(r"[0-9a-f]{32}")
_SCRIPT_LIMIT = 128 * 1024
_REQUEST_LIMIT = 1024 * 1024
_RESULT_LIMIT = 32 * 1024
_ERROR_LIMIT = 8 * 1024
_IDLE_INTERVAL = 1.0
_QUEUE_INTERVAL = 0.2
_ROOT = None


def _truncate(text, limit):
    return text.encode("utf-8", errors="replace")[:limit].decode("utf-8", errors="ignore")


class _Output(io.TextIOBase):
    def __init__(self):
        self._data = bytearray()

    def write(self, text):
        remaining = _RESULT_LIMIT - len(self._data)
        if remaining > 0:
            self._data.extend(text[:remaining].encode("utf-8", errors="replace")[:remaining])
        return len(text)

    def value(self):
        return self._data.decode("utf-8", errors="ignore")


def _inspect():
    import gpu

    scene = bpy.context.scene
    return {
        "blenderVersion": bpy.app.version_string,
        "gpu": {
            "backend": gpu.platform.backend_type_get(),
            "vendor": gpu.platform.vendor_get(),
            "renderer": gpu.platform.renderer_get(),
            "version": gpu.platform.version_get(),
            "deviceType": gpu.platform.device_type_get(),
        },
        "scene": {
            "name": scene.name,
            "objectCount": len(scene.objects),
            "renderEngine": scene.render.engine,
        },
    }


def _status(job, state, **fields):
    temporary = job / "status.tmp"
    temporary.write_text(json.dumps({"state": state, **fields}), encoding="utf-8")
    temporary.replace(job / "status.json")


def _read_request(request_path):
    with request_path.open("rb") as stream:
        data = stream.read(_REQUEST_LIMIT + 1)
    if len(data) > _REQUEST_LIMIT:
        raise ValueError("Blender job request is too large.")
    request = json.loads(data)
    if not isinstance(request, dict):
        raise ValueError("Invalid Blender job request.")
    return request


def _run(request, job):
    if request.get("action") == "inspect":
        return _inspect()
    script = request.get("script")
    if request.get("action") != "python" or not isinstance(script, str) or not script.strip():
        raise ValueError("Invalid Blender Python job.")
    if len(script.encode("utf-8")) > _SCRIPT_LIMIT:
        raise ValueError("Blender Python job exceeds 128 KiB.")

    output = _Output()
    namespace = {
        "__name__": "__main__",
        "bpy": bpy,
        "ORION_JOB_DIR": str(job / "out"),
    }
    command = compile(script, "orion-blender-" + job.name, "exec")
    with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
        exec(command, namespace)
    return namespace.get("ORION_RESULT", output.value())


def _finish_request(request_path):
    job = _ROOT / "jobs" / request_path.stem
    if not job.is_dir():
        request_path.unlink(missing_ok=True)
        return
    status = job / "status.json"
    if status.is_file():
        try:
            previous = json.loads(status.read_text(encoding="utf-8"))
        except ValueError:
            previous = None
        if not isinstance(previous, dict):
            _status(job, "failed", error="Blender's saved job status was invalid.")
        elif previous.get("state") == "running":
            _status(job, "failed", error="Blender restarted before this job finished.")
        request_path.unlink(missing_ok=True)
        return

    # Persist before executing editor commands so a restart never replays a partial edit.
    _status(job, "running")
    try:
        result = _run(_read_request(request_path), job)
        if not isinstance(result, str):
            result = json.dumps(result, ensure_ascii=False, allow_nan=False)
        if len(result.encode("utf-8", errors="replace")) > _RESULT_LIMIT:
            # Preserve structured results. Use an artifact for larger output.
            raise ValueError("ORION_RESULT exceeds 32 KiB. Write large results to ORION_JOB_DIR.")
        _status(job, "succeeded", result=result)
    except BaseException as failure:
        # A submitted script can raise SystemExit without closing the Blender editor.
        detail = "".join(traceback.format_exception_only(type(failure), failure)).strip()
        _status(job, "failed", error=_truncate(detail, _ERROR_LIMIT))
    request_path.unlink(missing_ok=True)


def _poll():
    try:
        pending = [
            request for request in (_ROOT / "pending").glob("*.json")
            if _JOB_ID.fullmatch(request.stem)
        ]
        if not pending:
            return _IDLE_INTERVAL
        oldest = min(pending, key=lambda request: request.stat().st_mtime_ns)
        _finish_request(oldest)
    except (OSError, ValueError):
        # Keep the editor alive if Android runs out of space or a job is interrupted.
        return _IDLE_INTERVAL
    return _QUEUE_INTERVAL if len(pending) > 1 else _IDLE_INTERVAL


def register():
    global _ROOT
    location = os.environ.get("ORION_BLENDER_BRIDGE_DIR")
    if not location or bpy.app.background:
        return
    directory = Path(location)
    if not directory.is_absolute() or directory.name != "orion-bridge":
        return
    _ROOT = directory
    if not bpy.app.timers.is_registered(_poll):
        bpy.app.timers.register(_poll, first_interval=_IDLE_INTERVAL, persistent=True)


def unregister():
    if bpy.app.timers.is_registered(_poll):
        bpy.app.timers.unregister(_poll)
