"""Tests for the hooks. Run with: python -m unittest discover -s .claude/hooks"""

import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import lint_kotlin
import protect_files
import run_tests

HOOKS = Path(__file__).resolve().parent


class FakeProject(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name).resolve()
        self.add("build.gradle.kts")
        self.add("host/build.gradle.kts", 'kotlin("jvm")')
        self.add("terminal/ui/build.gradle.kts", 'id("com.android.library")')
        self.add("host/src/main/kotlin/host/Main.kt")
        self.add("terminal/ui/src/main/kotlin/Screen.kt")

    def add(self, name: str, text: str = "") -> Path:
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        return path

    def event(self, name: str) -> dict:
        return {"session_id": "abc", "tool_input": {"file_path": str(self.root / name)}}


class ProtectFilesTest(FakeProject):
    def decision(self, name: str) -> str | None:
        output = protect_files.main(self.event(name), self.root).stdout
        return json.loads(output)["hookSpecificOutput"]["permissionDecision"] if output else None

    def test_denies_generated_and_protected_files(self):
        for name in (
            "build/ktlint-classpath.txt",
            "host/build/libs/host.jar",
            "gradle/wrapper/gradle-wrapper.properties",
            "gradlew",
            "gradlew.bat",
            "host/src/main/resources/tls/host-keystore.p12",
        ):
            with self.subTest(name):
                self.assertEqual("deny", self.decision(name))

    def test_asks_before_the_agent_changes_its_own_guardrails(self):
        self.assertEqual("ask", self.decision(".claude/settings.json"))
        self.assertEqual("ask", self.decision(".claude/hooks/protect_files.py"))

    def test_leaves_ordinary_files_alone(self):
        for name in (
            "host/src/main/kotlin/host/Main.kt",
            "host/src/main/kotlin/host/build/Builder.kt",
            "build.gradle.kts",
            ".claude/worktrees/feature/README.md",
        ):
            with self.subTest(name):
                self.assertIsNone(self.decision(name))

    def test_ignores_files_outside_the_project(self):
        self.assertIsNone(self.decision("../elsewhere/gradlew"))

    def test_sees_through_a_path_that_climbs_back_into_a_protected_folder(self):
        self.assertEqual("deny", self.decision("host/src/../build/out.txt"))

    def test_runs_as_claude_code_would_run_it(self):
        hook = subprocess.run(
            [sys.executable, str(HOOKS / "protect_files.py")],
            input=json.dumps(self.event("gradlew")),
            env={**os.environ, "CLAUDE_PROJECT_DIR": str(self.root)},
            capture_output=True,
            encoding="utf-8",
        )
        self.assertEqual(0, hook.returncode, hook.stderr)
        self.assertIn('"deny"', hook.stdout)


class LintKotlinTest(FakeProject):
    def setUp(self):
        super().setUp()
        jar = self.add("ktlint.jar")
        self.add("build/ktlint-classpath.txt", str(jar))
        patch = mock.patch.object(lint_kotlin, "java", return_value="java")
        patch.start()
        self.addCleanup(patch.stop)
        self.commands = []

    def lint(self, name: str, returncode: int = 0, output: str = ""):
        def run(command, **_):
            self.commands.append(command)
            return subprocess.CompletedProcess(command, returncode, output, "")

        return lint_kotlin.main(self.event(name), self.root, run)

    def test_passes_a_clean_file(self):
        self.assertEqual(0, self.lint("host/src/main/kotlin/host/Main.kt").code)
        self.assertEqual("host/src/main/kotlin/host/Main.kt", self.commands[0][-1])

    def test_sends_violations_back_to_the_agent(self):
        output = "Main.kt:1:1: bad spacing\n12:00 WARN some log line\n"
        result = self.lint("host/src/main/kotlin/host/Main.kt", 1, output)
        self.assertEqual(2, result.code)
        self.assertIn("bad spacing", result.stderr)
        self.assertNotIn("WARN", result.stderr)

    def test_a_broken_linter_is_reported_without_blaming_the_file(self):
        self.assertEqual(1, self.lint("host/src/main/kotlin/host/Main.kt", 1).code)

    def test_skips_files_that_are_not_kotlin(self):
        self.add("README.md")
        self.assertEqual(0, self.lint("README.md").code)
        self.assertEqual([], self.commands)

    def test_notes_the_edited_module(self):
        self.lint("host/src/main/kotlin/host/Main.kt")
        notes = (self.root / "build/agent-hooks/abc.modules").read_text(encoding="utf-8")
        self.assertEqual(f"{self.root}\thost\n", notes)


class RunTestsTest(FakeProject):
    def stop(self, returncode: int = 0, output: str = ""):
        self.commands = []

        def run(command, **_):
            self.commands.append(command)
            return subprocess.CompletedProcess(command, returncode, output)

        return run_tests.main({"session_id": "abc"}, self.root, run)

    def note(self, *modules: str):
        lines = "".join(f"{self.root}\t{module}\n" for module in modules)
        self.add("build/agent-hooks/abc.modules", lines)

    def test_does_nothing_when_no_module_was_edited(self):
        self.assertEqual("", self.stop().stdout)
        self.assertEqual([], self.commands)

    def test_tests_each_edited_module_once(self):
        self.note("host", "terminal/ui", "host")
        self.stop()
        tasks = [part for part in self.commands[0] if part.startswith(":")]
        self.assertEqual([":host:test", ":terminal:ui:testDebugUnitTest"], tasks)

    def test_failures_are_shown_to_the_user_without_blocking_the_agent(self):
        self.note("host")
        result = self.stop(1, "> Task :host:test FAILED\nMainTest > starts FAILED\nBUILD FAILED in 3s\n")
        self.assertEqual(0, result.code)
        output = json.loads(result.stdout)
        self.assertEqual(["systemMessage"], list(output))
        self.assertIn("MainTest > starts FAILED", output["systemMessage"])

    def test_forgets_the_modules_once_tested(self):
        self.note("host")
        self.stop()
        self.stop()
        self.assertEqual([], self.commands)


if __name__ == "__main__":
    unittest.main()
