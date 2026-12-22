"""Exercise orionctl argument parsing and request shapes without an Android session."""
import contextlib
import io
import json
import os
from pathlib import Path
import runpy
import sys
import unittest
from unittest.mock import MagicMock, Mock, patch

CLI = Path(__file__).resolve().parents[2] / "app/src/main/assets/linux/orionctl"


class WindowCliTest(unittest.TestCase):
    def run_cli(self, *args, ok=True, verified=True):
        main = runpy.run_path(str(CLI))["main"]
        request = Mock(return_value={"ok": ok, "layoutVerified": verified})
        with patch.dict(main.__globals__, request=request), patch.object(sys, "argv", ["orionctl", *args]):
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                try:
                    code = main()
                except SystemExit as error:
                    code = error.code
        return code, request

    def test_scoped_mcp_session(self):
        serve = runpy.run_path(str(CLI))["serve_stdio"]
        request = Mock(return_value={"ok": True, "cores": 8})
        def packet(method, **kwargs):
            return json.dumps(dict(jsonrpc="2.0", method=method, **kwargs))
        rows = [
            packet("tools/list", id=0),
            packet("initialize", id=1, params={"protocolVersion": "2025-06-18"}),
            packet("notifications/initialized"),
            packet("tools/list", id=2),
            packet("tools/call", id=3, params={"name": "orion_resources", "arguments": {}}),
            packet("tools/call", id=4, params={"name": "orion_resources", "arguments": {"scope": "other"}}),
            packet("tools/call", id=5, params={"name": "android.install"}),
            packet("tools/call", id=6, params={"name": "terminal"}),
        ]
        output = io.StringIO()
        with patch.dict(serve.__globals__, request=request):
            serve(rows, output)
        replies = list(map(json.loads, output.getvalue().splitlines()))
        self.assertEqual(list(range(7)), [item["id"] for item in replies])
        self.assertEqual(5, len(replies[2]["result"]["tools"]))
        self.assertFalse(replies[3]["result"]["isError"])
        for index in (0, 4, 5, 6):
            self.assertIn("error", replies[index])
        request.assert_called_once_with("system.status")

    def test_split_requires_revision_and_submits_only_once(self):
        rev = "s1_" + "a" * 43
        for confirmed, expected in ((True, 0), (False, 3)):
            code, call = self.run_cli("window.split", "first", "60", "--revision", rev, verified=confirmed)
            self.assertEqual(expected, code)
            call.assert_called_once_with("window.split", reference="first",
                                         extra={"firstPercent": 60, "revision": rev})
        for args in [("first", "60"), ("first", "100", "--revision", rev), ("first", "0", "--revision", rev),
                     ("first", "50.5", "--revision", rev), ("first", "60", "--revision", "g1_" + "a" * 43)]:
            code, call = self.run_cli("window.split", *args)
            self.assertEqual(2, code)
            call.assert_not_called()

    def test_pair_actions_require_split_revision_and_do_not_retry(self):
        rev = "s1_" + "z" * 43
        for op in ("window.swap", "window.unsplit"):
            for ok, verified, expected in [(True, True, 0), (True, False, 3), (True, None, 3), (False, False, 1)]:
                code, call = self.run_cli(op, "second", "--revision", rev, ok=ok, verified=verified)
                self.assertEqual(expected, code)
                call.assert_called_once_with(op, reference="second", extra={"revision": rev})
            for args in [("second",), ("", "--revision", rev), ("second", "--revision", "g1_" + "z" * 43),
                         ("second", "60", "--revision", rev)]:
                code, call = self.run_cli(op, *args)
                self.assertEqual(2, code)
                call.assert_not_called()

    def test_lost_pair_reply_does_not_replay(self):
        main = runpy.run_path(str(CLI))["main"]
        rev = "s1_" + "a" * 43
        for op in ("window.swap", "window.unsplit"):
            transport = MagicMock()
            channel = transport.socket.return_value.__enter__.return_value
            channel.makefile.return_value.__enter__.return_value = io.BytesIO(b"")
            argv = ["orionctl", op, "second", "--revision", rev]
            with patch.dict(main.__globals__, socket=transport), patch.object(sys, "argv", argv), \
                    patch.dict(os.environ, ORION_HOST_SCOPE="qa", ORION_HOST_SOCKET="fixture"), \
                    contextlib.redirect_stderr(io.StringIO()) as err:
                self.assertEqual(1, main())
            self.assertIn("Check window.list", err.getvalue())
            channel.sendall.assert_called_once()
            self.assertEqual(dict(version=1, scope="qa", operation=op, reference="second", revision=rev),
                             json.loads(channel.sendall.call_args.args[0]))

    def test_one_pixel(self):
        code, call = self.run_cli("window.adjust", "id-1", "wider", "1")
        self.assertEqual(0, code)
        call.assert_called_once_with("window.adjust", reference="id-1",
                                     extra={"direction": "wider", "amount": 1})

    def test_accepted_without_frame_is_not_retried(self):
        for verified in (False, None, "true"):
            code, call = self.run_cli("window.adjust", "id-1", "right", "1", verified=verified)
            self.assertEqual(3, code)
            call.assert_called_once()

    def test_navigation_requires_one_id(self):
        for operation in ("window.minimize", "window.focus", "window.restore"):
            code, call = self.run_cli(operation, "stable-id")
            self.assertEqual(0, code)
            call.assert_called_once_with(operation, "stable-id")
            for args in ((), ("",), ("one", "two")):
                code, call = self.run_cli(operation, *args)
                self.assertEqual(2, code)
                call.assert_not_called()

    def test_inventory(self):
        code, call = self.run_cli("window.list")
        self.assertEqual(0, code)
        call.assert_called_once_with("window.list", None)

    def test_geometry_revision(self):
        revision = "g1_" + "a" * 41 + "-_"
        code, call = self.run_cli("window.adjust", "id-1", "wider", "1", "--revision", revision)
        self.assertEqual(0, code)
        call.assert_called_once_with("window.adjust", reference="id-1",
                                     extra={"direction": "wider", "amount": 1, "revision": revision})
        for invalid in ("", "1", revision + "a", "g1_" + "/" * 43):
            code, call = self.run_cli("window.adjust", "id-1", "wider", "1", "--revision", invalid)
            self.assertEqual(2, code)
            call.assert_not_called()

    def test_revision_reaches_wire_once_even_on_refusal(self):
        main = runpy.run_path(str(CLI))["main"]
        revision = "g1_" + "a" * 43
        argv = ["orionctl", "window.adjust", "wid", "wider", "1", "--revision", revision]
        for ok in (True, False):
            transport = MagicMock()
            channel = transport.socket.return_value.__enter__.return_value
            reply = json.dumps({"ok": ok, "layoutVerified": ok}).encode() + b"\n"
            channel.makefile.return_value.__enter__.return_value = io.BytesIO(reply)
            with patch.dict(main.__globals__, socket=transport), patch.object(sys, "argv", argv), \
                    patch.dict(os.environ, ORION_HOST_SCOPE="qa", ORION_HOST_SOCKET="fixture"), \
                    contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(0 if ok else 1, main())
            channel.connect.assert_called_once_with("\0fixture")
            channel.sendall.assert_called_once()
            packet = json.loads(channel.sendall.call_args.args[0])
            self.assertEqual(dict(version=1, scope="qa", operation="window.adjust", reference="wid",
                                  direction="wider", amount=1, revision=revision), packet)

    def test_invalid_never_reaches_host(self):
        for direction, count in [("width", "4"), ("up", "0"), ("left", "-1"),
                                 ("down", "100001"), ("right", "1.5")]:
            code, call = self.run_cli("window.adjust", "id-2", direction, count)
            self.assertEqual(2, code)
            call.assert_not_called()

    def test_host_refusal(self):
        code, call = self.run_cli("window.adjust", "id-3", "down", "3", ok=False)
        self.assertEqual(1, code)
        call.assert_called_once()


if __name__ == "__main__":
    unittest.main()
