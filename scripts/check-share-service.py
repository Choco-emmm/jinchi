"""Run Android tests against an isolated loopback service with a disposable database."""
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import threading

root = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root / "campus_service"))
from server import make_server


def no_mail(*args):
    raise AssertionError("Email is not part of anonymous sharing")


if __name__ == "__main__":
    tasks = sys.argv[1:] or [":app:testDebugUnitTest", "--tests", "*DiscoveryUiTest.twoInstallationsAgainstLoopbackService"]
    with tempfile.TemporaryDirectory() as folder:
        with make_server(Path(folder) / "fixture.sqlite", no_mail, port=0) as api:
            thread = threading.Thread(target=api.serve_forever, daemon=True)
            thread.start()
            try:
                result = subprocess.run(["pwsh", "-NoProfile", "-File", "scripts/gradle.ps1", *tasks],
                    cwd=root, env=dict(os.environ, JINCHI_TEST_SERVICE_PORT=str(api.server_port)))
            finally:
                api.shutdown()
                thread.join()
            sys.exit(result.returncode)
