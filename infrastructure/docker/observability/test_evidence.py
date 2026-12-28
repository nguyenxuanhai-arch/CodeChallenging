import json
from pathlib import Path
import tempfile
import unittest

from evidence import summarize
from verify import query_panels


class EvidenceTests(unittest.TestCase):
    def test_empty_nan_and_zero_are_distinct(self):
        dashboard = json.loads(Path(__file__).with_name('platform.json').read_text(encoding='utf-8'))
        results = iter([[], ['NaN'], ['0']] + [['1']] * 7)

        def query(expr):
            self.assertTrue(expr)
            return {'status': 'success', 'data': {'resultType': 'vector',
                    'result': [{'value': [0, value]} for value in next(results)]}}

        rows = query_panels(dashboard, query)
        self.assertEqual([(r['samples'], r['finite']) for r in rows[:3]], [(0, 0), (1, 0), (1, 1)])

    def test_missing_id_or_forbidden_marker_stops_report(self):
        with tempfile.TemporaryDirectory() as directory:
            folder = Path(directory)
            for missing, matches in [(1, 0), (0, 1)]:
                report = dict(cases=1, events=[{}], missing=missing, forbiddenMatches=matches)
                (folder / 'http.json').write_text(json.dumps(report), encoding='utf-8')
                with self.assertRaises(ValueError):
                    summarize(folder)
