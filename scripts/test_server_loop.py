"""임시 서버에서 두 래퍼의 종료 판정을 검사한다."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPTS = Path(__file__).resolve().parent
MARKER = ".sharedfate-world-reset.pending"


class ServerLoopTest(unittest.TestCase):
    def test_disabled_without_python(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            for name in ("python", "python3"):
                stub = root / name
                stub.write_bytes(b"#!/bin/sh\nexit 127\n")
                stub.chmod(0o755)
            self.check_loop(root, "bash", "disabled")

    def test_decisions(self):
        for shell in ("bash", "powershell"):
            for case in ("missing", "cancelled", "mismatch", "enabled", "disabled", "wipe", "v1", "dotdot", "dot"):
                with self.subTest(shell=shell, case=case), tempfile.TemporaryDirectory() as tmp:
                    self.check_loop(Path(tmp).resolve(), shell, case)

    def check_loop(self, root, shell, case):
        (root / "fabric-server-launch.jar").touch()
        (root / "eula.txt").write_text("eula=true\n")
        (root / "world").mkdir()
        (root / "config").mkdir()
        (root / "my results").mkdir()
        config = root / "config/sharedfate-ops.json"
        config.write_text(json.dumps({"enabled": case != "disabled", "resultDir": "my results"}))
        result = {"run_id": "Run" if case == "mismatch" else "run",
                  "outcome": "cancelled" if case == "cancelled" else "wipe"}
        if case != "missing":
            (root / "my results/run.json").write_text(json.dumps(result))

        world_name = {"dotdot": "..", "dot": "."}.get(case, "world")
        if shell == "bash":
            fake = root / "fake"
            fake.write_bytes(f"""#!/bin/sh
echo start >> calls
if test -f pending; then mv pending {MARKER}; elif test -f off; then cp off config/sharedfate-ops.json; fi
exit 7
""".encode())
            fake.chmod(0o755)
            git_bash = Path(os.environ.get("ProgramFiles", "C:/Program Files")) / "Git/bin/bash.exe"
            bash = os.environ.get("BASH_EXE") or (str(git_bash) if git_bash.exists() else "bash")
            world = subprocess.check_output([bash, "-c", "pwd -P"], cwd=root, text=True).strip() + "/" + world_name
            cmd = [bash, (SCRIPTS / "sharedfate-server-loop.sh").as_posix(), "--root", ".", "--java", "./fake"]
        else:
            fake = root / "fake.cmd"
            fake.write_text(f"""@echo off
echo start >> calls
if exist pending (
move pending {MARKER}
) else (
if exist off copy /y off config\\sharedfate-ops.json
)
exit /b 7
""")
            world = str(root) + "\\" + world_name
            cmd = ["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                   SCRIPTS / "sharedfate-server-loop.ps1", "-ServerRoot", root, "-JavaExecutable", fake]

        if case != "enabled":
            (root / "off").write_text('{"enabled":false}')
        marked = case not in ("enabled", "disabled")
        if marked:
            version = "v1" if case in ("v1", "dotdot", "dot") else "v2"
            lines = [f"sharedfate-world-reset-{version}", world]
            if version == "v2":
                lines.append("run")
            (root / "pending").write_bytes(("\n".join(lines) + "\n").encode())
        env = dict(os.environ, PATH=str(root) + os.pathsep + os.environ["PATH"])
        proc = subprocess.run(cmd, cwd=root, env=env, capture_output=True, timeout=25)
        reset = case in ("wipe", "v1")
        self.assertTrue(root.is_dir(), proc.stderr)
        self.assertEqual((root / "world").exists(), not reset, proc.stderr)
        self.assertEqual((root / MARKER).exists(), marked and not reset)
        expected = 3 if case == "enabled" else 2 if reset else 1
        self.assertEqual(len((root / "calls").read_text().splitlines()), expected, proc.stderr)
        if case == "enabled" or (marked and not reset):
            self.assertTrue(proc.stderr and proc.returncode != 0)
        else:
            self.assertEqual(proc.returncode, 7, proc.stderr)
        if shell == "bash" and case in ("dotdot", "dot"):
            self.assertIn("월드 경로에 . 이나 .. 가 들어 있습니다".encode(), proc.stderr)


if __name__ == "__main__":
    unittest.main()
