"""Offline tests of the companion queue and Blender-facing contract."""

import importlib.util
import json
import os
from pathlib import Path
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch


_HERE = Path(__file__).resolve().parent
_STARTUP = _HERE / "scripts" / "startup" / "orion_bridge.py"


class BridgeTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = (Path(self.directory.name) / "orion-bridge").resolve()
        (self.root / "pending").mkdir(parents=True)
        spec = importlib.util.spec_from_file_location("orion_bridge", _STARTUP)
        self.bridge = importlib.util.module_from_spec(spec)
        self.timers = Mock()
        self.timers.is_registered.return_value = False
        self.bpy = SimpleNamespace(
            app=SimpleNamespace(background=False, timers=self.timers, version_string="5.3.1"),
            context=SimpleNamespace(scene=SimpleNamespace(
                name="Scene", objects=["Cube", "Camera"], render=SimpleNamespace(engine="BLENDER_EEVEE"),
            )),
        )
        self.gpu = SimpleNamespace(platform=SimpleNamespace(
            backend_type_get=lambda: "VULKAN",
            vendor_get=lambda: "ARM",
            renderer_get=lambda: "Mali-G615",
            version_get=lambda: "1.3",
            device_type_get=lambda: "UNKNOWN",
        ))
        dependencies = patch.dict(sys.modules, {"bpy": self.bpy, "gpu": self.gpu})
        dependencies.start()
        self.addCleanup(dependencies.stop)
        spec.loader.exec_module(self.bridge)
        with patch.dict(os.environ, {"ORION_BLENDER_BRIDGE_DIR": str(self.root)}):
            self.bridge.register()

    def submit(self, request, index=0):
        job_id = f"{index:032x}"
        job = self.root / "jobs" / job_id
        (job / "out").mkdir(parents=True)
        entry = self.root / "pending" / (job_id + ".json")
        entry.write_text(json.dumps(request), encoding="utf-8")
        return job, entry

    def status(self, job):
        return json.loads((job / "status.json").read_text(encoding="utf-8"))

    def test_main_thread_timer_and_runtime_inspection(self):
        self.timers.register.assert_called_once_with(
            self.bridge._poll, first_interval=1.0, persistent=True,
        )
        job, entry = self.submit({"action": "inspect"})
        self.bridge._poll()
        report = json.loads(self.status(job)["result"])
        self.assertEqual(report["gpu"]["backend"], "VULKAN")
        self.assertEqual(report["gpu"]["renderer"], "Mali-G615")
        self.assertEqual(report["scene"]["objectCount"], 2)
        self.assertFalse(entry.exists())

    def test_python_writes_artifact_and_structured_result(self):
        job, _ = self.submit({"action": "python", "script": (
            "from pathlib import Path\n"
            "Path(ORION_JOB_DIR, 'scene.txt').write_text(bpy.context.scene.name)\n"
            "ORION_RESULT = {'engine': bpy.context.scene.render.engine}\n"
        )})
        self.bridge._poll()
        state = self.status(job)
        self.assertEqual(state["state"], "succeeded")
        self.assertEqual(json.loads(state["result"]), {"engine": "BLENDER_EEVEE"})
        self.assertEqual((job / "out" / "scene.txt").read_text(), "Scene")

    def test_script_failure_leaves_next_job_runnable(self):
        first, _ = self.submit({"action": "python", "script": "raise SystemExit(2)"})
        self.bridge._poll()
        second, _ = self.submit({"action": "python", "script": "print('ready')"}, index=1)
        self.bridge._poll()
        self.assertEqual(self.status(first)["state"], "failed")
        self.assertIn("SystemExit", self.status(first)["error"])
        self.assertEqual(self.status(second), {"state": "succeeded", "result": "ready\n"})

    def test_crash_recovery_never_replays_script(self):
        job, entry = self.submit({"action": "python", "script": (
            "from pathlib import Path\nPath(ORION_JOB_DIR, 'replayed').touch()"
        )})
        self.bridge._status(job, "running")
        self.bridge._poll()
        self.assertEqual(self.status(job)["state"], "failed")
        self.assertFalse((job / "out" / "replayed").exists())
        self.assertFalse(entry.exists())

    def test_script_limit_and_stdout_cap(self):
        too_large, _ = self.submit({"action": "python", "script": "#" * (128 * 1024 + 1)})
        self.bridge._poll()
        self.assertIn("exceeds 128 KiB", self.status(too_large)["error"])

        noisy, _ = self.submit({"action": "python", "script": "print('x' * (256 * 1024))"}, index=1)
        self.bridge._poll()
        self.assertEqual(len(self.status(noisy)["result"]), 32 * 1024)


if __name__ == "__main__":
    unittest.main()
