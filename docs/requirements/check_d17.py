"""Validate the published D17 v1.1 traceability tables, not application behavior."""
import csv
import graphlib
import json
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent
SOURCE = ROOT.parent / "design" / "CC-22_D16_Trace_Matrix_v1.0.csv"


def read(path):
    with path.open(encoding="utf-8-sig", newline="") as stream:
        return list(csv.DictReader(stream))


def table(name):
    return read(ROOT / f"CC-23_D17_{name}_1.1.csv")


def codes(value):
    return set(value.split(", ")) if value else set()


def check_matrix(matrix, legacy):
    source = read(SOURCE)
    assert len(source) == len(matrix) == 69
    by_case = {r["Ca"]: r for r in matrix}
    assert len(by_case) == 69
    assert set(by_case) == {r["Ca D13/D14/D15"] for r in source}
    # Explicit D15 §1, §4 and §5; D13 FR-14 checks notification behavior.
    expected_multi = {
        "AC-Q1": {"FR-14", "FR-19"},
        "AC-Q2": {"FR-07", "FR-15"},
        "AC-Q3": {"FR-15", "FR-19"},
        "AC-T3": {"FR-09"},
        "AC-T4": {"FR-09"},
        "AC-T5": {"FR-11"},
        "AC-T6": {"FR-08", "FR-11"},
        "FR-14/01": {"FR-19"},
        "FR-14/02": {"FR-19"},
    }
    for i in range(1, 7):
        expected_multi.setdefault(f"AC-T{i}", set()).update(
            {"FR-07", "FR-14", "FR-15"}
        )
    for case in ("AC-H1", "AC-H2"):
        expected_multi[case] = {"FR-20", "NFR-06"} | {
            f"AI-{i:02d}" for i in range(1, 5)
        }
    official = {f"{typ}-{i:02d}" for typ, count in
                (("FR", 20), ("AI", 4), ("NFR", 8))
                for i in range(1, count + 1)}
    seen = set()
    for s in source:
        k = s["Ca D13/D14/D15"]
        row = by_case[k]
        keys = codes(row["Yêu cầu chính thức"])
        seen.update(keys)
        assert keys <= official and keys, k
        assert row["AC"] == s["AC nguồn"], k
        assert row["UI"] == s["Màn hình"], k
        assert row["UC nguồn"] == s["Use case"], k
        assert row["Quy tắc"] == s["Quy tắc D15"], k
        need = expected_multi.get(k, set()).copy()
        if s["Yêu cầu"] in official:
            need.add(s["Yêu cầu"])
        assert need <= keys, (k, need - keys)
        if k not in ("AC-Q2", "AC-Q3", "AC-T4"):
            assert row["Kỳ vọng"] == s["Kỳ vọng"], k
        else:
            assert row["Kỳ vọng"], k
        test_ids = codes(row["Kiểm chứng"])
        assert test_ids and all(re.fullmatch(r"CC-\d+", x) for x in test_ids), k
        links = set(row["Jira kiểm chứng"].split(" | "))
        assert links == {f"https://haixuan.atlassian.net/browse/{x}" for x in test_ids}, k
        assert row["Trạng thái"] == "Chưa chạy", k
    assert seen == official
    assert all(x in by_case["AC-Q2"]["Kỳ vọng"] for x in ("41", "42", "8 điểm", "Chọn 41"))
    assert all(x in by_case["AC-Q3"]["Kỳ vọng"] for x in ("Chặn bản 8", "không gửi thông báo", "giữ bản công bố trước", "đăng 9 đúng một lần"))
    assert "không tăng hạng công khai" in by_case["AC-T4"]["Kỳ vọng"]
    for case in ("AC-NFR-07-01", "AC-NFR-07-02"):
        assert {"CC-124", "CC-126"} <= codes(by_case[case]["Kiểm chứng"]), case
    snapshot = json.loads((ROOT / "d17_legacy_source.json").read_text())
    assert len(legacy) == len(snapshot["rows"]) == 48
    assert [list(row.values())[:4] for row in legacy] == snapshot["rows"]
    assert len({row["FR cũ"] for row in legacy}) == 48
    assert sum(row["Đích hoặc phạm vi"].startswith("Ngoài MVP") for row in legacy) == 19
    for old in legacy:
        dest = old["Đích hoặc phạm vi"].split()[0]
        required = {row["AC"] for row in matrix if dest in codes(row["Yêu cầu chính thức"])}
        assert old["AC cùng yêu cầu"] == "Không áp dụng" if not required else codes(old["AC cùng yêu cầu"]) == required, old["FR cũ"]
    for row in matrix:
        required = {"FR-" + old["FR cũ"] for old in legacy
                    if old["Đích hoặc phạm vi"].split()[0] in codes(row["Yêu cầu chính thức"])}
        assert codes(row["Mã cũ cùng yêu cầu"]) == required, row["Ca"]


class Regression(unittest.TestCase):
    def setUp(self):
        self.matrix = table("Matrix")
        self.legacy = table("Legacy")

    def test_all_cases_and_legacy(self):
        check_matrix(self.matrix, self.legacy)

    def test_missing_q2_requirement(self):
        next(r for r in self.matrix if r["Ca"] == "AC-Q2")["Yêu cầu chính thức"] = "FR-15"
        with self.assertRaises(AssertionError):
            check_matrix(self.matrix, self.legacy)

    def test_missing_q3_requirement(self):
        next(r for r in self.matrix if r["Ca"] == "AC-Q3")["Yêu cầu chính thức"] = "FR-15"
        with self.assertRaises(AssertionError):
            check_matrix(self.matrix, self.legacy)

    def test_missing_q3_legacy(self):
        row = next(r for r in self.legacy if r["FR cũ"] == "53")
        row["AC cùng yêu cầu"] = row["AC cùng yêu cầu"].replace(", AC-Q3", "")
        with self.assertRaises(AssertionError):
            check_matrix(self.matrix, self.legacy)

    def test_missing_clean_build_link(self):
        row = next(r for r in self.matrix if r["Ca"] == "AC-NFR-07-02")
        row["Kiểm chứng"] = "CC-120, CC-126"
        row["Jira kiểm chứng"] = "https://haixuan.atlassian.net/browse/CC-120 | https://haixuan.atlassian.net/browse/CC-126"
        with self.assertRaises(AssertionError):
            check_matrix(self.matrix, self.legacy)

    def test_blocks(self):
        rows = table("Blocks")
        edges = {(r["Đầu vào"], r["Đầu ra"]) for r in rows}
        assert len(rows) == len(edges) == 313
        assert sum(bool(r["Bổ sung D17"]) for r in rows) == 11
        graph = {f"CC-{i}": set() for i in range(1, 161)}
        for a, b in edges:
            assert a in graph and b in graph and a != b
            graph[b].add(a)
        assert len(list(graphlib.TopologicalSorter(graph).static_order())) == 160


if __name__ == "__main__":
    unittest.main(verbosity=2)
