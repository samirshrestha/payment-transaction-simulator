"""Stop hook: runs the tests of the modules the agent edited during the turn.

The result is shown to the user only. It never makes the agent continue, so a test that is
failing on purpose (the red step of TDD) stays failing until whoever owns the code fixes it.
"""

import json
import subprocess
from pathlib import Path

from common import Result, edited_modules_file, gradle_wrapper, run_hook

MAX_LINES = 15


def test_task(checkout: Path, module: str) -> str:
    script = (checkout / module / "build.gradle.kts").read_text(encoding="utf-8")
    name = "testDebugUnitTest" if "com.android" in script else "test"
    return f":{module.replace('/', ':')}:{name}"


def failures(output: str) -> list[str]:
    lines = [
        line.strip()
        for line in output.splitlines()
        if line.startswith("e: ") or (line.rstrip().endswith("FAILED") and "BUILD" not in line)
    ]
    # Compile errors and some build problems have neither, so fall back to Gradle's summary.
    if not lines:
        lines = [line for line in output.splitlines() if line.strip()][-MAX_LINES:]
    extra = len(lines) - MAX_LINES
    return lines[:MAX_LINES] + ([f"... and {extra} more"] if extra > 0 else [])


def run_tests(checkout: Path, modules: list[str], run) -> str:
    tasks = [test_task(checkout, module) for module in modules]
    names = " ".join(tasks)
    try:
        tests = run(
            [gradle_wrapper(checkout), *tasks, "--parallel", "--continue", "--console=plain"],
            cwd=checkout,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            encoding="utf-8",
            errors="replace",
            timeout=540,
        )
    except (OSError, subprocess.SubprocessError) as error:
        return f"Tests could not run ({names}): {error}"
    if tests.returncode == 0:
        return f"Tests passed: {names}"
    return "\n".join([f"Tests FAILED: {names}", *failures(tests.stdout)])


def main(event: dict, root: Path, run=subprocess.run) -> Result:
    marker = edited_modules_file(root, event.get("session_id", ""))
    if not marker.is_file():
        return Result()
    edited: dict[str, set[str]] = {}
    for line in marker.read_text(encoding="utf-8").splitlines():
        checkout, module = line.split("\t")
        edited.setdefault(checkout, set()).add(module)
    marker.unlink()

    report = "\n".join(
        run_tests(Path(checkout), sorted(modules), run) for checkout, modules in edited.items()
    )
    # Kept on disk as well, in case the message isn't displayed.
    (marker.parent / "last-test-report.txt").write_text(report + "\n", encoding="utf-8")
    return Result(stdout=json.dumps({"systemMessage": report}))


if __name__ == "__main__":
    run_hook(main)
