"""Regression checks for the CC-76 local evidence comparison."""
from copy import deepcopy
import unittest

from verify import compare


class ComparisonTest(unittest.TestCase):
    def setUp(self):
        self.first = {"id": "a", "lock": {"fixtures": "v1"},
                      "results": [{"image": "image1", "runExit": 0, "outputBytes": 2}]}
        self.second = deepcopy(self.first)
        self.second["id"] = "b"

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
        for result in ([], [{"image": "image2", "runExit": 0, "outputBytes": 2}],
                       [{"image": "image1", "runExit": 137, "outputBytes": 0}]):
            with self.subTest(result=result), self.assertRaises(ValueError):
                compare(self.first, dict(self.second, results=result))


if __name__ == "__main__":
    unittest.main()
