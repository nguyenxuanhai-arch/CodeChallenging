"""Render only allowlisted counts and service names from E05."""
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
from tempfile import TemporaryDirectory
from uuid import uuid4


HERE = Path(__file__).resolve().parent
PLATFORM = HERE.parent / 'platform'
STEPS = {
    'http': [HERE / 'verify.py'],
    'amqp': [PLATFORM / 'probe.py'],
    'identity': [PLATFORM / 'verify_identity.py'],
    'queries': [HERE / 'verify.py', '--monitoring'],
}


def fingerprint(paths):
    digest = hashlib.sha256()
    for path in sorted(paths):
        digest.update(path.name.encode())
        with path.open('rb') as source:
            for chunk in iter(lambda: source.read(1024 * 1024), b''):
                digest.update(chunk)
    return digest.hexdigest()


def versions():
    sys.path.insert(0, str(PLATFORM))
    try:
        from platform_stack import BACKEND, SERVICES
    finally:
        sys.path.pop(0)
    jars = []
    for service in SERVICES:
        jar, = (BACKEND / service / 'target').glob(service + '-*.jar')
        jars.append(jar)
    scripts = {args[0] for args in STEPS.values()} | {
        Path(__file__).resolve(), HERE / 'test_contract.py', PLATFORM / 'platform_stack.py',
        BACKEND.parent / 'scripts/platform_env.py'}
    return {'apps': fingerprint(jars), 'scripts': fingerprint(scripts)}


def run(root):
    folder = root / uuid4().hex
    folder.mkdir(parents=True)
    print('E05', folder, flush=True)
    revision = versions()
    for command in ([PLATFORM / 'platform_stack.py', 'smoke'], [HERE / 'test_contract.py']):
        subprocess.run([sys.executable, *command], check=True)
    with TemporaryDirectory(dir=folder) as scratch:
        for step, args in STEPS.items():
            raw = Path(scratch) / (step + '.json')
            subprocess.run([sys.executable, *args, '--report', raw], check=True)
            data = json.loads(raw.read_text(encoding='utf-8'))
            with (folder / raw.name).open('x', encoding='utf-8') as out:
                json.dump(dict(runId=folder.name, step=step, versions=revision, data=data), out)
    if versions() != revision:
        raise ValueError('Application or script changed during E05')
    report = summarize(folder, revision)
    pending = folder / 'E05.tmp'
    pending.write_text(report, encoding='utf-8')
    pending.rename(folder / 'E05.md')
    print(folder / 'E05.md')
    return folder


def summarize(folder, revision):
    def load(name):
        item = json.loads((folder / name).read_text(encoding='utf-8'))
        if (item.get('runId') != folder.name or item.get('step') != Path(name).stem
                or item.get('versions') != revision):
            raise ValueError(f'Wrong run, step or version: {name}')
        return item['data']

    lines = ['# E05 — Kiểm tra tích hợp', '', f"Lượt {folder.name}", '',
             f"SHA-256 JAR {revision['apps']}", '', f"SHA-256 script {revision['scripts']}", '',
             'Thứ tự hoàn tất ghi nhận từ log theo đồng hồ máy thử', '']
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
    run(PLATFORM / 'build/e05')
