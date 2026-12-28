"""Require real Maven test evidence on each fresh runner."""
import os
import json
from pathlib import Path
from xml.etree import ElementTree

totals = dict(tests=0, failures=0, errors=0, skipped=0)
for report in Path("target").glob("*-reports/TEST-*.xml"):
    suite = ElementTree.parse(report).getroot()
    for key in totals:
        totals[key] += int(suite.attrib[key])
with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf8") as output:
    print(Path.cwd().name, totals, file=output)
if not totals["tests"] or any(totals[k] for k in ("failures", "errors", "skipped")):
    raise SystemExit("Missing, failed or skipped tests")
module = Path.cwd().name
record = dict(module=module, sha=os.environ["GITHUB_SHA"], **totals)
Path(module + ".json").write_text(json.dumps(record), encoding="utf8")
