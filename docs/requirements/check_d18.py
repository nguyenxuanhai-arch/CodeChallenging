"""Validate supplementary case index; does not execute product cases."""
import csv
import re
from pathlib import Path
from collections import Counter
ROOT = Path(__file__).resolve().parent

def read(name):
    with (ROOT / name).open(encoding="utf-8-sig", newline="") as f:
        return list(csv.DictReader(f))

def check(rows):
    keys = {(r["Nguồn"], r["Mã ca"]) for r in rows}
    assert len(rows) == len(keys) == 87
    assert Counter(r["Nguồn"] for r in rows) == {"D10": 42, "D09": 18, "D08": 6, "D14": 8, "D15": 13}
    assert {("D10", f"TC-{i:02d}") for i in range(1, 43)} <= keys
    assert {("D09", f"TC-{i:02d}") for i in range(1, 19)} <= keys
    assert {("D08", f"T{i}") for i in range(17, 23)} <= keys
    assert {("D14", f"E{i:02d}") for i in range(1, 9)} <= keys
    matrix = read("CC-23_D17_Matrix_1.1.csv")
    assert len(matrix) == 69
    assert {r["Mã ca"] for r in rows if r["Nguồn"] == "D15"} == {r["Ca"] for r in matrix if r["Ca"].startswith("AC-")}
    for r in rows:
        assert r["Điều kiện"] and r["Kỳ vọng"] and r["Chi tiết nguồn"]
        assert all(re.fullmatch(r"CC-\d+", x) for x in r["Jira kiểm chứng"].split(", "))
        assert r["Trạng thái"] == "Chưa chạy"
    index = {(r["Nguồn"], r["Mã ca"]): r for r in rows}
    assert "40/50" in index["D10", "TC-36"]["Điều kiện"]
    assert "49/50" in index["D15", "AC-H1"]["Điều kiện"]
    assert "1 ms" in index["D15", "AC-T1"]["Điều kiện"]
    assert "không mở được dòng riêng" in index["D15", "AC-T6"]["Kỳ vọng"]
    assert "60 giây" in index["D10", "TC-39"]["Kỳ vọng"]

if __name__ == "__main__":
    rows = read("CC-24_D18_Checklist_1.0.csv")
    check(rows)
    try:
        check([r for r in rows if (r["Nguồn"], r["Mã ca"]) != ("D10", "TC-36")])
    except AssertionError:
        pass
    else:
        raise AssertionError("Missing TC-36 was not detected")
    bad = [dict(r) for r in rows]
    next(r for r in bad if (r["Nguồn"], r["Mã ca"]) == ("D10", "TC-36"))["Điều kiện"] = "49/50"
    try:
        check(bad)
    except AssertionError:
        pass
    else:
        raise AssertionError("Conflated TC-36 was not detected")
    print("D18: 87 supplementary rows; all 3 checks passed (index, missing case, conflated case).")
