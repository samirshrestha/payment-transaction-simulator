"""Shared helpers for the project's Claude Code hooks."""

import json
import os
import shutil
import sys
from dataclasses import dataclass
from pathlib import Path


@dataclass
class Result:
    """What a hook hands back to Claude Code."""

    code: int = 0
    stdout: str = ""
    stderr: str = ""


def project_dir() -> Path:
    configured = os.environ.get("CLAUDE_PROJECT_DIR")
    return Path(configured) if configured else Path(__file__).resolve().parents[2]


def locate(file_path: str, root: Path) -> tuple[Path, Path] | None:
    """Splits a path into (checkout, path inside it), or None if it is outside the project.

    A git worktree under .claude/worktrees counts as a checkout of its own.
    """
    root = root.resolve()
    try:
        relative = (root / file_path).resolve().relative_to(root)
    except ValueError:
        return None
    parts = relative.parts
    if len(parts) > 3 and parts[0] == ".claude" and parts[1] == "worktrees":
        return root.joinpath(*parts[:3]), Path(*parts[3:])
    return root, relative


def gradle_wrapper(checkout: Path) -> str:
    return str(checkout / ("gradlew.bat" if os.name == "nt" else "gradlew"))


def java() -> str:
    home = os.environ.get("JAVA_HOME")
    if home:
        candidate = Path(home) / "bin" / ("java.exe" if os.name == "nt" else "java")
        if candidate.is_file():
            return str(candidate)
    found = shutil.which("java")
    if found:
        return found
    raise FileNotFoundError("Java not found: set JAVA_HOME or put java on PATH.")


def edited_modules_file(root: Path, session_id: str) -> Path:
    """Where the modules edited during the current turn are noted."""
    name = "".join(c for c in session_id if c.isalnum() or c == "-") or "session"
    return root / "build" / "agent-hooks" / f"{name}.modules"


def run_hook(main) -> None:
    """Reads the event from stdin, runs the hook and exits with its result."""
    event = json.loads(sys.stdin.buffer.read().decode("utf-8"))
    result = main(event, project_dir())
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
    sys.stdout.write(result.stdout)
    sys.stderr.write(result.stderr)
    sys.exit(result.code)
