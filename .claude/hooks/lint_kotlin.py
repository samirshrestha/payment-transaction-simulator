"""PostToolUse hook: runs ktlint on the Kotlin file the agent just edited.

Violations go back to the agent. The file is never rewritten here.
It also notes the module of any edited file, so run_tests.py knows what to test when the turn ends.
"""

import os
import re
import subprocess
from pathlib import Path

from common import Result, edited_modules_file, gradle_wrapper, java, locate, run_hook


def module_of(checkout: Path, relative: Path) -> str | None:
    """The folder of the module that owns the file, or None for files of the root project."""
    for folder in list(relative.parents)[:-1]:
        if (checkout / folder / "build.gradle.kts").is_file():
            return folder.as_posix()
    return None


def ktlint_classpath(checkout: Path, run) -> str:
    """Asks Gradle for ktlint's classpath once, and again only after the build script changes."""
    cache = checkout / "build" / "ktlint-classpath.txt"
    script = checkout / "build.gradle.kts"
    if cache.is_file() and cache.stat().st_mtime >= script.stat().st_mtime:
        classpath = cache.read_text(encoding="utf-8").strip()
        if all(Path(jar).is_file() for jar in classpath.split(os.pathsep)):
            return classpath

    run(
        [gradle_wrapper(checkout), "writeKtlintClasspath", "--quiet"],
        cwd=checkout,
        capture_output=True,
        check=True,
        timeout=90,
    )
    cache.touch()  # Gradle leaves an unchanged file alone, which would keep it looking stale.
    return cache.read_text(encoding="utf-8").strip()


def main(event: dict, root: Path, run=subprocess.run) -> Result:
    file_path = event.get("tool_input", {}).get("file_path")
    location = locate(file_path, root) if file_path else None
    if location is None:
        return Result()
    checkout, relative = location
    if not (checkout / relative).is_file():
        return Result()

    module = module_of(checkout, relative)
    # Any file of a module can break its tests, a manifest or a resource too. Notes can't.
    if module and relative.suffix != ".md":
        marker = edited_modules_file(root, event.get("session_id", ""))
        marker.parent.mkdir(parents=True, exist_ok=True)
        with marker.open("a", encoding="utf-8") as notes:
            notes.write(f"{checkout}\t{module}\n")

    if relative.suffix not in (".kt", ".kts"):
        return Result()

    try:
        command = [java(), "-cp", ktlint_classpath(checkout, run), "com.pinterest.ktlint.Main"]
        lint = run(
            command + [relative.as_posix()],
            cwd=checkout,
            capture_output=True,
            encoding="utf-8",
            errors="replace",
            timeout=60,
        )
    except (OSError, subprocess.SubprocessError) as error:
        # Exit 1 shows the problem to the user without sending the agent off to fix it.
        return Result(code=1, stderr=f"Lint hook could not run ktlint: {error}")

    if lint.returncode == 0:
        return Result()
    # ktlint also prints log lines and a summary, which would only be noise to the agent.
    violations = [line for line in lint.stdout.splitlines() if re.search(r":\d+:\d+: ", line)]
    if violations:
        header = f"ktlint found problems in {relative.as_posix()}:"
        return Result(code=2, stderr="\n".join([header, *violations]) + "\n")
    return Result(code=1, stderr=f"Lint hook: ktlint failed.\n{lint.stdout}{lint.stderr}")


if __name__ == "__main__":
    run_hook(main)
