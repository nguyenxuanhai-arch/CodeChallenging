"""NFR-05 E05: only synthetic inputs, no request payloads in evidence."""
import argparse
import base64
from concurrent.futures import ThreadPoolExecutor
import json
from pathlib import Path
import re
import secrets
from time import sleep
from urllib.error import HTTPError
from urllib.request import build_opener, ProxyHandler, Request

client = build_opener(ProxyHandler({}))
base = 'http://127.0.0.1:'
marker = 'log-probe-' + secrets.token_hex(16)


def read(port, path, headers=None):
    with client.open(Request(base + str(port) + path, headers=headers or {}), timeout=8) as response:
        return json.load(response)


def exercise(index):
    headers = {'Authorization': 'Bearer ' + marker, 'Cookie': 'session=' + marker,
               'X-Request-ID': marker, 'baggage': 'secret=' + marker,
               'traceparent': '00-' + '1' * 32 + '-' + '2' * 16 + '-01'}
    data = None
    if index % 2:
        data = json.dumps(dict(password=marker, code=marker, hiddenTest=marker,
                               prompt=marker, transcript=marker)).encode()
        headers['Content-Type'] = 'application/json'
    request = Request(base + '8080/api/v1/auth/sessions', data, headers)
    try:
        client.open(request, timeout=15).close()
    except HTTPError as error:
        if error.code not in (400, 401, 422):
            raise
        result = json.load(error)
        return error.headers['X-Request-ID'], result['traceId'], error.code
    raise AssertionError('Expected rejected synthetic credentials')


def verify(folder):
    with ThreadPoolExecutor(max_workers=4) as pool:
        cases = list(pool.map(exercise, range(8)))
    sleep(1)
    records = []
    leaks = 0
    for log in folder.glob('*.log'):
        data = log.read_text(encoding='utf-8', errors='replace')
        leaks += data.count(marker)
        if log.name in ('api-gateway.log', 'auth-service.log'):
            records.extend(json.loads(line) for line in data.splitlines() if line.startswith('{'))
    if not records:
        raise AssertionError('No structured logs')
    events = []
    for request, trace, status in cases:
        matches = [r for r in records if r.get('requestId') == request and r.get('traceId') == trace
                   and r.get('duration', -1) >= 0 and r.get('outcome') == str(status)]
        services = {r['service'] for r in matches}
        if services == {'api-gateway', 'auth-service'} and re.fullmatch('[0-9a-f]{32}', trace) and trace != '1'*32:
            events.append(dict(requestId=request, traceId=trace, status=status,
                               path='api-gateway -> auth-service -> problem+json'))
    missing = len(cases) - len(events)
    report = dict(scope='HTTP synthetic rejection only', cases=len(cases), events=events,
                  missing=missing, missingRatio=missing/len(cases), forbiddenMatches=leaks)
    print(json.dumps(report, indent=2))
    if missing or leaks or any(len({case[i] for case in cases}) != len(cases) for i in (0,1)):
        raise AssertionError('Correlation, isolation or redaction failure')
    for port in [8761, *range(8080, 8086)]:
        with client.open(base + str(port) + '/actuator/prometheus', timeout=8) as result:
            metrics = result.read().decode()
        if 'jvm_memory_used_bytes' not in metrics or marker in metrics or re.search(
                r'[,{}](?:requestId|traceId|receiptId|judgingRunId|userId|eventId|attemptId)=', metrics, re.I):
            raise AssertionError(('Unsafe or missing metrics', port))
    print('Seven local metric endpoints checked')


def monitoring():
    env = Path(__file__).resolve().parents[1] / 'platform/.env'
    settings = dict(line.split('=', 1) for line in env.read_text(encoding='utf-8-sig').splitlines()
                    if '=' in line and not line.lstrip().startswith('#'))
    grafana = int(settings['GRAFANA_PORT'])
    targets = read(int(settings['PROMETHEUS_PORT']), '/api/v1/targets')['data']['activeTargets']
    failed = [t['labels']['application'] for t in targets if t['health'] != 'up']
    if len(targets) != 7 or failed:
        raise AssertionError(('Prometheus targets', len(targets), failed))
    path = '/api/dashboards/uid/service-monitoring'
    try:
        read(grafana, path)
    except HTTPError as error:
        if error.code != 401:
            raise
    else:
        raise AssertionError('Grafana dashboard accessible without authentication')
    username = settings['GRAFANA_ADMIN_USERNAME']
    password = settings['GRAFANA_ADMIN_PASSWORD']
    credentials = base64.b64encode(f'{username}:{password}'.encode()).decode()
    headers = {'Authorization': f'Basic {credentials}'}
    dashboard = read(grafana, path, headers)['dashboard']
    if len(dashboard['panels']) != 8:
        raise AssertionError('Grafana dashboard missing')
    result = read(grafana, '/api/datasources/proxy/uid/platform-metrics/api/v1/query?query=up', headers)
    if sum(float(row['value'][1]) for row in result['data']['result']) != 7:
        raise AssertionError('Grafana data source is unavailable')
    print('Prometheus 7/7 UP, Grafana eight panels with working datasource')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--logs', type=Path, default=Path(__file__).resolve().parents[1] / 'platform/build')
    parser.add_argument('--monitoring', action='store_true')
    args = parser.parse_args()
    if args.monitoring:
        monitoring()
    else:
        verify(args.logs)
