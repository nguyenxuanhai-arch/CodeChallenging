"""Judging and AI usage examples for consumers without a runtime yet."""
import json
from pathlib import Path
import unittest


def ai_sample(attempts):
    """Synthetic D24 adapter. Milliseconds from original acceptance, no provider call."""
    last = attempts[-1]
    sample = {'cc.ai.request': last['end'], 'cc.ai.retry': len(attempts) - 1,
              'cc.ai.timeout': sum(a['result'] == 'TIMEOUT' for a in attempts)}
    for stage in ('retrieval', 'generation', 'validation'):
        sample['cc.ai.' + stage] = sum(a.get(stage, 0) for a in attempts)
    if 'first' in last:
        sample['cc.ai.first.content'] = last['first']
    for direction in ('in', 'out'):
        if all(direction in a for a in attempts):
            sample['cc.ai.tokens.' + direction] = sum(a[direction] for a in attempts)
    if all('cost' in a for a in attempts):
        sample['cc.ai.cost'] = sum(a['cost'] for a in attempts)
    return sample


class ContractTest(unittest.TestCase):
    def test_timeout_followed_by_non_streaming_retry(self):
        sample = ai_sample([dict(result='TIMEOUT', end=200, generation=180),
                            dict(result='OK', end=350, retrieval=20, generation=100, validation=30)])
        self.assertEqual(sample['cc.ai.request'], 350)
        self.assertEqual(sample['cc.ai.generation'], 280)
        self.assertEqual(sample['cc.ai.retry'], 1)
        self.assertEqual(sample['cc.ai.timeout'], 1)
        self.assertNotIn('cc.ai.first.content', sample)
        self.assertNotIn('cc.ai.cost', sample)
        self.assertNotIn('cc.ai.tokens.in', sample)

    def test_streaming_usage(self):
        sample = ai_sample([{'result': 'OK', 'first': 120, 'end': 350, 'in': 20, 'out': 80, 'cost': 0}])
        self.assertEqual(sample['cc.ai.first.content'], 120)
        self.assertEqual(sample['cc.ai.tokens.in'], 20)
        self.assertEqual(sample['cc.ai.tokens.out'], 80)
        self.assertEqual(sample['cc.ai.cost'], 0)

    def test_retry_and_rejudge_are_distinct(self):
        fixture = Path(__file__).resolve().parents[3] / 'backend/contracts/fixtures/events-v1.json'
        event = json.loads(fixture.read_text(encoding='utf-8'))[0]
        self.assertEqual(event['eventType'], 'JudgingRunRequested')
        payload = event['payload']
        self.assertNotIn('traceId', event)
        rows = [dict(payload, attemptId='a'), dict(payload, attemptId='b'),
                dict(payload, judgingRunId='rejudge', attemptId='c')]
        self.assertEqual(len({r['receiptId'] for r in rows}), 1)
        self.assertEqual(len({r['judgingRunId'] for r in rows}), 2)
        self.assertEqual(len({r['attemptId'] for r in rows}), 3)


if __name__ == '__main__':
    unittest.main()
