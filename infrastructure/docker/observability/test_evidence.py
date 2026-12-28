import json
from pathlib import Path
import subprocess
import tempfile
import unittest

from unittest.mock import patch

from evidence import run, summarize
from verify import query_panels


REVISION = dict(apps='a' * 64, scripts='b' * 64)


class EvidenceTests(unittest.TestCase):
    @patch('evidence.versions', return_value=REVISION)
    def test_failed_http_never_reuses_successful_run(self, _versions):
        def success(command, check):
            self.assertTrue(check)
            if '--report' not in command:
                return
            path = command[-1]
            if path.stem == 'amqp':
                data = [dict(operation=op, eventId='e', traceId='t', requestId='r',
                             receiptId='receipt', judgingRunId='run')
                        for op in ('publish.confirm', 'timeout.nack', 'redelivery.ack')]
            elif path.stem == 'queries':
                data = [dict(panel=i, ref='A', samples=1, finite=1) for i in range(1, 9)]
                data.extend(dict(panel=i, ref='B', samples=1, finite=1) for i in (4, 5))
            else:
                services = ['api-gateway', 'auth-service']
                if path.stem == 'identity':
                    services.append('user-service')
                event = dict(requestId='r', traceId='a' * 32, completed=[dict(service=s) for s in services])
                data = dict(cases=1, events=[event], missing=0, forbiddenMatches=0)
            path.write_text(json.dumps(data), encoding='utf-8')

        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            with patch('evidence.subprocess.run', side_effect=success):
                old = run(root)
            previous = (old / 'E05.md').read_bytes()
            failure = subprocess.CalledProcessError(1, 'verify.py')
            with patch('evidence.subprocess.run', side_effect=[None, None, failure]) as execute:
                with self.assertRaises(subprocess.CalledProcessError):
                    run(root)
                self.assertEqual(execute.call_args.args[0][-1].name, 'http.json')
            new, = set(root.iterdir()) - {old}
            self.assertFalse((new / 'E05.md').exists())
            self.assertEqual(previous, (old / 'E05.md').read_bytes())
            (new / 'http.json').write_bytes((old / 'http.json').read_bytes())
            with self.assertRaisesRegex(ValueError, 'Wrong run'):
                summarize(new, REVISION)
            with self.assertRaisesRegex(ValueError, 'Wrong run'):
                summarize(old, dict(REVISION, apps='c' * 64))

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
                (folder / 'http.json').write_text(json.dumps(dict(runId=folder.name, step='http',
                                                                  versions=REVISION, data=report)), encoding='utf-8')
                with self.assertRaisesRegex(ValueError, 'Incomplete or unsafe'):
                    summarize(folder, REVISION)
