"""NFR-05 E05: only synthetic inputs, no request payloads in evidence."""
import argparse
import base64
from concurrent.futures import ThreadPoolExecutor
import json
import math
from pathlib import Path
import re
import secrets
import ssl
from time import sleep
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import build_opener, HTTPSHandler, ProxyHandler, Request

client = build_opener(ProxyHandler({}))
base = 'http://127.0.0.1:'
service_base = 'https://127.0.0.1:'
marker = 'log-probe-' + secrets.token_hex(16)


def read(port, path, headers=None):
    with client.open(Request(base + str(port) + path, headers=headers or {}), timeout=8) as response:
        return json.load(response)


def exercise(index, gateway, secure):
    headers = {'Authorization': 'Bearer ' + marker, 'Cookie': 'session=' + marker,
               'X-Request-ID': marker, 'baggage': 'secret=' + marker,
               'traceparent': '00-' + '1' * 32 + '-' + '2' * 16 + '-01'}
    data = None
    if index % 2:
        data = json.dumps(dict(password=marker, code=marker, hiddenTest=marker,
                               prompt=marker, transcript=marker)).encode()
        headers['Content-Type'] = 'application/json'
    request = Request(service_base + str(gateway) + '/api/v1/auth/sessions', data, headers)
    try:
        secure.open(request, timeout=15).close()
    except HTTPError as error:
        if error.code not in (400, 401, 422):
            raise
        result = json.load(error)
        return error.headers['X-Request-ID'], result['traceId'], error.code
    raise AssertionError('Expected rejected synthetic credentials')


def verify(folder, settings):
    ca = Path(__file__).resolve().parents[3] / 'backend/build/tls/ca.pem'
    secure = build_opener(ProxyHandler({}), HTTPSHandler(context=ssl.create_default_context(cafile=str(ca))))
    ports = [int(settings[name + '_PORT']) for name in (
        'DISCOVERY_SERVER', 'API_GATEWAY', 'AUTH_SERVICE', 'USER_SERVICE',
        'PROBLEM_SERVICE', 'SUBMISSION_SERVICE', 'JUDGING_SERVICE')]
    with ThreadPoolExecutor(max_workers=4) as pool:
        cases = list(pool.map(lambda index: exercise(index, ports[1], secure), range(8)))
    sleep(1)
    records = []
    leaks = 0
    for name in ('api-gateway', 'auth-service', 'user-service', 'problem-service',
                 'submission-service', 'judging-service', 'discovery-server'):
        log = folder / (name + '.log')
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
        if (services == {'api-gateway', 'auth-service'} and re.fullmatch('[0-9a-f]{32}', trace)
                and trace != '1'*32 and request and re.fullmatch('[0-9a-f-]{36}', request)):
            events.append(dict(requestId=request, traceId=trace, status=status,
                               completed=[dict(service=r['service'], durationMs=r['duration'])
                                          for r in sorted(matches, key=lambda r: r['@timestamp'])]))
    missing = len(cases) - len(events)
    report = dict(scope='HTTP synthetic rejection only', cases=len(cases), events=events,
                  missing=missing, missingRatio=missing/len(cases), forbiddenMatches=leaks)
    print(f'HTTP {len(events)}/{len(cases)}, missing={missing}, forbiddenMatches={leaks}')
    if missing or leaks or any(len({case[i] for case in cases}) != len(cases) for i in (0,1)):
        raise AssertionError('Correlation, isolation or redaction failure')
    for port in ports:
        with secure.open(service_base + str(port) + '/actuator/prometheus', timeout=8) as result:
            metrics = result.read().decode()
        if 'jvm_memory_used_bytes' not in metrics or marker in metrics or re.search(
                r'[,{}](?:requestId|traceId|receiptId|judgingRunId|userId|eventId|attemptId)=', metrics, re.I):
            raise AssertionError(('Unsafe or missing metrics', port))
    print('Seven local metric endpoints checked')
    return report


def query_panels(dashboard, query):
    results = []
    for panel in dashboard['panels']:
        for target in panel['targets']:
            response = query(target['expr'])
            if response['status'] != 'success' or response['data']['resultType'] != 'vector':
                raise AssertionError('Invalid PromQL response')
            rows = response['data']['result']
            finite = sum(math.isfinite(float(row['value'][1])) for row in rows)
            results.append(dict(panel=panel['id'], ref=target['refId'], expr=target['expr'],
                                samples=len(rows), finite=finite, state='DATA' if finite else 'NO_DATA'))
    return results


def monitoring(settings):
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
    prefix = '/api/datasources/proxy/uid/platform-metrics/api/v1/query?'
    return query_panels(dashboard, lambda expr: read(grafana, prefix + urlencode({'query': expr}), headers))


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--logs', type=Path, default=Path(__file__).resolve().parents[1] / 'platform/build')
    parser.add_argument('--monitoring', action='store_true')
    parser.add_argument('--report', type=Path)
    args = parser.parse_args()
    env = Path(__file__).resolve().parents[1] / 'platform/.env'
    settings = dict(line.split('=', 1) for line in env.read_text(encoding='utf-8-sig').splitlines()
                    if '=' in line and not line.lstrip().startswith('#'))
    if args.monitoring:
        report = monitoring(settings)
        for row in report:
            print(row['panel'], row['ref'], row['state'], row['finite'])
    else:
        report = verify(args.logs, settings)
    if args.monitoring and (len(report) != 10 or any(
            row['panel'] in (1, 2, 3, 8) and not row['finite'] for row in report)):
        raise SystemExit('Missing baseline samples or dashboard queries')
    if args.report:
        with args.report.open('x', encoding='utf-8') as output:
            json.dump(report, output)
