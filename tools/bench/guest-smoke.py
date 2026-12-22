"""Run inside an Orion terminal. Only a temporary child of the active workspace is used."""
import http.client
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import time


def main():
    results = {}
    started = time.monotonic()
    with tempfile.TemporaryDirectory(prefix="orion-smoke-", dir=os.environ["ORION_WORKSPACE"]) as folder:
        root = Path(folder)

        def run(*cmd):
            return subprocess.run(cmd, cwd=root, text=True, capture_output=True, timeout=45, check=True).stdout.strip()

        (root / "package.json").write_text('{"private":true}')
        (root / "api").mkdir()
        (root / "api/requirements.txt").touch()
        (root / "native").mkdir()
        (root / "native/Makefile").touch()
        (root / "native/main.cpp").touch()
        (root / "node_modules").mkdir()
        (root / "node_modules/Cargo.toml").touch()
        (root / "server.js").write_text("""
const http = require('node:http');
const server = http.createServer((req,res) => res.end(JSON.stringify({answer: 6 * 7})));
server.listen(0, '127.0.0.1', () => console.log(server.address().port));
""")
        report = json.loads(run("orionctl", "doctor", root.name))
        results["stacks"] = [item["type"] for item in report["components"]]
        results["workers"] = report["recommendedWorkers"]
        results["kit"] = report["orionAndroidKitReady"]
        assert results["stacks"] == ["JavaScript / TypeScript", "Python", "Make", "C++"]
        assert {"git", "node", "python3"}.issubset(report["toolsOnPath"])
        results["outsideDenied"] = subprocess.run(
            ["orionctl", "doctor", ".."], capture_output=True, timeout=20).returncode == 1
        assert results["outsideDenied"]
        run("git", "init", "-q")
        run("git", "add", "server.js")
        results["git"] = "A  server.js" in run("git", "status", "--porcelain")
        assert results["git"]
        with subprocess.Popen(["node", "server.js"], cwd=root, text=True, stdout=subprocess.PIPE) as server:
            try:
                import select
                if not select.select([server.stdout], [], [], 15)[0]:
                    raise TimeoutError("Node did not publish a port")
                port = int(server.stdout.readline())
                for index in range(20):
                    client = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
                    try:
                        client.request("GET", "/")
                        response = client.getresponse()
                        assert response.status == 200 and json.loads(response.read()) == {"answer": 42}
                    finally:
                        client.close()
                results["http"] = index + 1
                if shutil.which("javac") and shutil.which("java"):
                    (root / "Demo.java").write_text('class Demo { public static void main(String[] args) { System.out.print(42); } }')
                    run("javac", "Demo.java")
                    assert run("java", "-cp", ".", "Demo") == "42"
                    results["java"] = True
                else:
                    results["java"] = "JDK unavailable"
            finally:
                server.terminate()
                try:
                    server.wait(5)
                except subprocess.TimeoutExpired:
                    server.kill()
    results["seconds"] = round(time.monotonic() - started, 2)
    return results


if __name__ == "__main__":
    print(json.dumps(main()))
