"""Render only allowlisted counts and service names from E05."""
import json
from pathlib import Path
import re


def summarize(folder):
    def load(name):
        return json.loads((folder / name).read_text(encoding='utf-8'))

    lines = ['# E05 — Kiểm tra tích hợp', '', 'Thứ tự hoàn tất ghi nhận từ log theo đồng hồ máy thử', '']
    for name, services in [('http', {'api-gateway', 'auth-service'}),
                           ('identity', {'api-gateway', 'auth-service', 'user-service'})]:
        report = load(name + '.json')
        total = report['cases']
        events = report['events']
        if (not total or len(events) != total or report['missing'] or report['forbiddenMatches']
                or len({e['requestId'] for e in events}) != total
                or len({e['traceId'] for e in events}) != total):
            raise ValueError(f'Incomplete or unsafe evidence: {name}')
        lines.append(f'- {name} · {total}/{total} ca, thiếu ID 0%, dấu cấm 0.')
        for index, event in enumerate(events, 1):
            path = [e['service'] for e in event['completed']]
            if (set(path) != services or not event['requestId']
                    or not re.fullmatch('[a-f0-9]{32}', event['traceId'])):
                raise ValueError(f'Invalid correlation: {name}')
            lines.append(f"  - Ca {index} · " + ' → '.join(path))

    broker = load('amqp.json')
    sequence = [e['operation'] for e in broker]
    if sequence != ['publish.confirm', 'timeout.nack', 'redelivery.ack']:
        raise ValueError('Missing AMQP delivery')
    for key in ('eventId', 'traceId', 'requestId', 'receiptId', 'judgingRunId'):
        if not broker[0][key] or len({e[key] for e in broker}) != 1:
            raise ValueError(f'AMQP missing or inconsistent {key}')
    lines.append('- RabbitMQ chẩn đoán · 1/1 ca, thiếu ID 0%. ' + ' → '.join(sequence))
    lines.extend(['', '## Mẫu Prometheus tại thời điểm truy vấn', '',
                  '| Biểu đồ | Truy vấn | Tổng mẫu | Mẫu hữu hạn |',
                  '| --- | --- | ---: | ---: |'])
    samples = load('queries.json')
    if len(samples) != 10 or {q['panel'] for q in samples} != set(range(1, 9)):
        raise ValueError('Missing dashboard queries')
    for row in samples:
        if not re.fullmatch('[A-Z]', row['ref']) or (row['panel'] in (1, 2, 3, 8) and not row['finite']):
            raise ValueError('Invalid reference or missing baseline samples')
        lines.append('| {panel:d} | {ref} | {samples:d} | {finite:d} |'.format(**row))
    lines.extend(['', 'Quét dấu cấm trên bảy JVM local và ba JVM HTTPS Identity.',
                  'RabbitMQ dùng consumer chẩn đoán với lỗi mô phỏng. Chưa đo Worker, chấm lại và AI thật.', ''])
    return '\n'.join(lines)


if __name__ == '__main__':
    build = Path(__file__).resolve().parents[1] / 'platform/build'
    (build / 'E05.md').write_text(summarize(build), encoding='utf-8')
