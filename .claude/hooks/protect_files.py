"""PreToolUse hook: stops edits to generated and protected files.

It only sees the Edit and Write tools. A shell command can still change these files.
"""

import json
from pathlib import Path

from common import Result, locate, run_hook


def decide(checkout: Path, relative: Path) -> tuple[str, str] | None:
    """Returns (decision, reason), or None to leave the edit to the normal permission rules."""
    parts = [part.lower() for part in relative.parts]
    if not parts:
        return None

    # Only a build/ folder that Gradle owns, not a source package that happens to be called build.
    for index, part in enumerate(parts[:-1]):
        owner = checkout.joinpath(*relative.parts[:index])
        if part == "build" and (owner / "build.gradle.kts").is_file():
            return "deny", "build/ holds generated output. Change the source that produces it."

    if parts[:2] == ["gradle", "wrapper"] or parts in (["gradlew"], ["gradlew.bat"]):
        return "deny", "The Gradle wrapper is generated. Update it with `./gradlew wrapper`."

    if parts[:5] == ["host", "src", "main", "resources", "tls"]:
        return "deny", "The dev TLS keystore is protected. Ask the repository owner to change it."

    if parts[0] == ".claude":
        return "ask", "This changes the agent's own settings or guardrails."

    return None


def main(event: dict, root: Path) -> Result:
    file_path = event.get("tool_input", {}).get("file_path")
    location = locate(file_path, root) if file_path else None
    decision = decide(*location) if location else None
    if decision is None:
        return Result()
    output = {
        "hookSpecificOutput": {
            "hookEventName": "PreToolUse",
            "permissionDecision": decision[0],
            "permissionDecisionReason": decision[1],
        }
    }
    return Result(stdout=json.dumps(output))


if __name__ == "__main__":
    run_hook(main)
