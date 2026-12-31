"""Regression checks for the CC-76 local evidence comparison."""
from copy import deepcopy
import hashlib
from pathlib import Path
import subprocess
import sys
import unittest
from unittest.mock import patch

from check_archive import restore
import verify
from verify import compare


class RepositoryLayoutTest(unittest.TestCase):
    def test_verify_from_repository_root(self):
        root = next(p for p in Path(__file__).resolve().parents
                    if (p / "docs/repository-structure.md").is_file())
        resources = root / "backend/judging-service/src"
        self.assertEqual(root, verify.ROOT)
        self.assertEqual(resources / "main/resources/runtimes.json", verify.CONFIG)
        self.assertEqual(resources / "main/resources/runtime-lock.json", verify.LOCK)
        self.assertEqual(resources / "test/resources/runtime-cases.json", verify.CASES)
        for path in (verify.CONFIG, verify.LOCK, verify.CASES):
            self.assertTrue(path.is_file(), path)
        for script in ("verify.py", "check_archive.py"):
            with self.subTest(script=script):
                result = subprocess.run(
                    [sys.executable, "-B", f"infrastructure/docker/runtimes/{script}", "--help"],
                    cwd=root, capture_output=True, timeout=15)
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertIn(script.encode(), result.stdout)


class RestoreTest(unittest.TestCase):
    @patch("check_archive.subprocess.run")
    def test_bad_checksum_before_load(self, load):
        with self.assertRaisesRegex(ValueError, "checksum"):
            restore(Path(__file__), "0" * 64)
        load.assert_not_called()

    @patch("check_archive.subprocess.run")
    @patch("check_archive.subprocess.check_output", return_value="sha256:other")
    @patch("check_archive.check", return_value={"cc-runtime-java:1": "sha256:expected"})
    def test_existing_different_image(self, check, lookup, load):
        path = Path(__file__)
        with self.assertRaisesRegex(ValueError, "Refusing"):
            restore(path, hashlib.sha256(path.read_bytes()).hexdigest())
        load.assert_not_called()


class ComparisonTest(unittest.TestCase):
    def setUp(self):
        self.first = {"id": "a", "lock": {"fixtures": "v1"},
                      "results": [{"runId": "1", "image": "image1", "runExit": 0, "outputBytes": 2}]}
        self.second = deepcopy(self.first)
        self.second["id"] = "b"
        self.second["results"][0]["runId"] = "2"

    def test_duplicate_run(self):
        self.second["results"][0]["runId"] = "1"
        with self.assertRaises(ValueError):
            compare(self.first, self.second)

    def test_distinct_runs(self):
        compare(self.first, self.second)

    def test_reused_evidence(self):
        with self.assertRaises(ValueError):
            compare(self.first, self.first)

    def test_changed_fixtures(self):
        self.second["lock"]["fixtures"] = "v2"
        with self.assertRaises(ValueError):
            compare(self.first, self.second)

    def test_missing_or_changed_result(self):
        for result in ([], [{"runId": "2", "image": "image2", "runExit": 0, "outputBytes": 2}],
                       [{"runId": "2", "image": "image1", "runExit": 137, "outputBytes": 0}]):
            with self.subTest(result=result), self.assertRaises(ValueError):
                compare(self.first, dict(self.second, results=result))


if __name__ == "__main__":
    unittest.main()
