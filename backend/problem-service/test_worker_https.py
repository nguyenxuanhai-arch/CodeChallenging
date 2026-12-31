"""CC-66: run packaged Auth, Problem and Gateway with a local HTTPS lease stub.

Run from the repository root after Maven verify. Requires Docker, postgres:16,
JDK 21, Python 3.11+ and cryptography. Never reads the service .env files.
"""
import base64
import ipaddress
import json
import os
import secrets
import socket
import ssl
import subprocess
import tempfile
import threading
import time
from contextlib import ExitStack
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import parse_qs, urlsplit
from urllib.request import HTTPSHandler, ProxyHandler, Request, build_opener

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding, rsa
from cryptography.hazmat.primitives.serialization import pkcs12

HOST = '127.0.0.1'
MARKER = 'fake-private-' + secrets.token_hex(12)
LEASE = '/internal/v1/submission/judging-attempts/attempt1/lease'
RUNNER = '/internal/v1/problem/test-suites/suite1/attempts/attempt1?leaseGeneration=2'
API = json.loads(Path('backend/contracts/http/v1/internal.openapi.json').read_text(encoding='utf8'))


def check(ok, message):
    if not ok:
        raise AssertionError(message)


def free_port():
    with socket.socket() as sock:
        sock.bind((HOST, 0))
        return sock.getsockname()[1]


def tls(folder, password):
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    name = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, 'localhost')])
    now = datetime.now(timezone.utc)
    cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name)
            .public_key(key.public_key()).serial_number(x509.random_serial_number())
            .not_valid_before(now - timedelta(minutes=1)).not_valid_after(now + timedelta(days=1))
            .add_extension(x509.SubjectAlternativeName([x509.IPAddress(ipaddress.ip_address(HOST))]), False)
            .sign(key, hashes.SHA256()))
    enc = serialization.BestAvailableEncryption(password.encode())
    pem = folder / 'test.pem'
    pem.write_bytes(cert.public_bytes(serialization.Encoding.PEM))
    private = folder / 'key.pem'
    private.write_bytes(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, enc))
    (folder / 'server.p12').write_bytes(pkcs12.serialize_key_and_certificates(b'local', key, cert, None, enc))
    subprocess.run(['keytool', '-importcert', '-noprompt', '-keystore', str(folder / 'trust.p12'),
                    '-storetype', 'PKCS12', '-storepass:env', 'STORE_PASSWORD', '-file', str(pem)],
                   env={**os.environ, 'STORE_PASSWORD': password}, check=True)
    server = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    server.load_cert_chain(pem, private, password)
    client = build_opener(ProxyHandler({}), HTTPSHandler(context=ssl.create_default_context(cafile=str(pem))))
    return server, client


def docker(*args, **options):
    return subprocess.check_output(['docker', *args], text=True, **options).strip()


def database(stack):
    password = secrets.token_hex(36)
    cid = docker('run', '--rm', '-d', '-p', '127.0.0.1::5432', '-e', 'POSTGRES_PASSWORD',
                 'postgres:16', env={**os.environ, 'POSTGRES_PASSWORD': password})
    stack.callback(docker, 'stop', cid)
    port = int(docker('port', cid, '5432/tcp').rsplit(':', 1)[1])
    for _ in range(60):
        if not subprocess.call(['docker', 'exec', cid, 'pg_isready', '-q', '-h', HOST, '-U', 'postgres']):
            break
        time.sleep(1)
    for db in ['auth_test', 'problem_test']:
        docker('exec', cid, 'createdb', '-U', 'postgres', db)
    return cid, port, password


def seed(cid):
    sql = """
    SET search_path=problem_v1;
    BEGIN;
    INSERT INTO problem(problem_id,slug,visibility,state) VALUES ('p','fixture','PUBLIC','DRAFT');
    INSERT INTO problem_version VALUES ('v1','p',1,'Fixture','EASY','text','in','out','limits',
        ARRAY['JAVA'],1000,256,gen_random_uuid(),'fixture',now(),now());
    UPDATE problem SET state='PUBLISHED',current_version_id='v1' WHERE problem_id='p';
    INSERT INTO version_control(problem_version_id,problem_id,state,comparator_version_id)
        SELECT 'v1','p','PUBLISHED',comparator_version_id FROM comparator_version LIMIT 1;
    INSERT INTO test_suite_version(test_suite_version_id,problem_version_id,content_revision,suite_no,
        comparator_version_id,state,created_by,change_reason)
        SELECT 'suite1','v1',1,1,comparator_version_id,'DRAFT',gen_random_uuid(),'fixture' FROM version_control;
    INSERT INTO test_content VALUES (gen_random_uuid(),'MARKER'),(gen_random_uuid(),'output');
    INSERT INTO test_case SELECT gen_random_uuid(),'suite1',1,'HIDDEN',i.content_id,o.content_id,true,NULL,NULL
        FROM test_content i,test_content o WHERE i.body='MARKER' AND o.body='output';
    UPDATE test_suite_version SET state='VERIFIED',sealed_at=now(),verification_ref='fixture';
    INSERT INTO verification_evidence VALUES ('suite1','runtime');
    UPDATE test_suite_version SET state='PUBLISHED';
    UPDATE version_control SET active_suite='suite1';
    COMMIT;
    """
    docker('exec', '-i', cid, 'psql', '-v', 'ON_ERROR_STOP=1', '-U', 'postgres', '-d', 'problem_test',
           input=sql.replace('MARKER', MARKER))


def decode(value):
    return base64.urlsafe_b64decode(value + '===')


def verify(token, keys, subject, audience, scope):
    h, b, sig = token.split('.')
    header = json.loads(decode(h))
    check(header['alg'] == 'RS256', 'algorithm')
    key = next(k for k in keys if k['kid'] == header['kid'])
    public = rsa.RSAPublicNumbers(int.from_bytes(decode(key['e']), 'big'),
                                  int.from_bytes(decode(key['n']), 'big')).public_key()
    public.verify(decode(sig), (h + '.' + b).encode(), padding.PKCS1v15(), hashes.SHA256())
    c = json.loads(decode(b))
    check(c['iss'] == 'auth-service' and c['sub'] == subject and c['scope'] == scope
          and c['aud'] in (audience, [audience]) and c['exp'] > time.time(), 'workload claims')
    return c

def validate(schema, body):
    script = """
    const Ajv = require('ajv/dist/2020').default;
    const ajv = new Ajv({strict: false});
    require('ajv-formats')(ajv);
    const [schema, body] = JSON.parse(require('fs').readFileSync(0, 'utf8'));
    if (!ajv.validate(schema, body)) process.exit(1);
    """
    subprocess.run(['node', '-e', script], cwd='.github/tooling', check=True,
                   input=json.dumps([API['components']['schemas'][schema], body]), text=True)


class Submission(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        uri = urlsplit(self.path)
        q = parse_qs(uri.query)
        auth = self.headers.get('Authorization', '')
        check(auth.startswith('Bearer '), 'lease authorization')
        verify(auth[7:], self.server.keys, 'problem-service', 'submission-service', 'lease:inspect')
        check(uri.path == LEASE and q == dict(workerId=[self.server.worker], leaseGeneration=['2'],
                                              testSuiteVersionId=['suite1']), 'lease request')
        self.server.calls += 1
        expiry = datetime.now(timezone.utc) + timedelta(seconds=60)
        data = dict(judgingRunId='run1', attemptId='attempt1', workerId='worker-01', receiptId='receipt1',
                    problemVersionId='v1', testSuiteVersionId='suite1', runtimeVersionId='runtime',
                    leaseGeneration=2, expiresAt=expiry.isoformat(), language='JAVA', timeLimitMs=1000,
                    memoryLimitBytes=268435456, validUntilClockSource='SUBMISSION_SERVER')
        data.update(self.server.overrides)
        check(set(data) == set(API['components']['schemas']['AttemptLease']['required']), 'lease schema')
        if self.server.worker != 'worker-01':
            data = dict(type='about:blank', title='Stale lease', status=409, code='LEASE_STALE', traceId='fixture')
            validate('Problem', data)
            self.send_response(409)
            self.send_header('Content-Type', 'application/problem+json')
        else:
            validate('AttemptLease', data)
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
        self.end_headers()
        self.wfile.write(json.dumps(data).encode())


def call(client, port, path, headers, body=None):
    req = Request(f'https://{HOST}:{port}{path}', data=body, headers=headers)
    try:
        with client.open(req, timeout=20) as r:
            return r.status, r.read(), r.headers
    except HTTPError as exc:
        return exc.code, exc.read(), exc.headers


def stop(process):
    if process.poll() is None:
        process.terminate()
        process.wait(timeout=20)


def start(stack, folder, name, port, config, routes):
    jar, = Path('backend', name, 'target').glob('*.jar')
    log = stack.enter_context((folder / name).open('wb'))
    env = {k: v for k, v in os.environ.items() if k.upper() in
           ('PATH', 'JAVA_HOME', 'SYSTEMROOT', 'TEMP', 'TMP', 'HOME', 'USERPROFILE', 'WINDIR')}
    env.update(config, SERVER_PORT=str(port), SERVER_ADDRESS=HOST,
               SPRING_APPLICATION_JSON=json.dumps({'spring.cloud.discovery.client.simple.instances': routes}))
    process = subprocess.Popen([JAVA, '-Xmx384m', '-jar', str(jar.resolve())], cwd=folder,
                               env=env, stdout=log, stderr=subprocess.STDOUT)
    stack.callback(stop, process)
    return process


def main(folder, stack):
    password = secrets.token_hex(24)
    server, client = tls(folder, password)
    sub = ThreadingHTTPServer((HOST, 0), Submission)
    sub.socket = server.wrap_socket(sub.socket, server_side=True)
    stack.callback(sub.server_close)
    sub.calls = 0
    cid, db_port, db_password = database(stack)
    ports = {n: free_port() for n in ['auth-service', 'problem-service', 'api-gateway']}
    auth, problem, gateway = ports.values()
    routes = {n: [{'uri': f'https://{HOST}:{p}'}] for n, p in
              [('auth-service', auth), ('problem-service', problem), ('submission-service', sub.server_port)]}
    problem_key, gateway_key, first, second = [secrets.token_hex(40) for _ in range(4)]
    shared = dict(SERVER_SSL_ENABLED='true', SERVER_SSL_KEY_STORE=(folder / 'server.p12').as_uri(),
                  SERVER_SSL_KEY_STORE_PASSWORD=password, EUREKA_CLIENT_ENABLED='false',
                  EUREKA_CLIENT_TLS_ENABLED='false', EUREKA_CLIENT_TLS_TRUST_STORE=(folder / 'trust.p12').as_uri(),
                  EUREKA_CLIENT_TLS_TRUST_STORE_PASSWORD=password, SPRING_PROFILES_ACTIVE='test')
    db = dict(SPRING_DATASOURCE_USERNAME='postgres', SPRING_DATASOURCE_PASSWORD=db_password)
    jdbc = f'jdbc:postgresql://{HOST}:{db_port}/'
    configs = {
        'auth-service': dict(shared, **db, SPRING_DATASOURCE_URL=jdbc + 'auth_test',
                             IDENTITY_PROBLEM_SECRET=problem_key, IDENTITY_GATEWAY_SECRET=gateway_key,
                             IDENTITY_USER_SECRET=secrets.token_hex(40),
                             IDENTITY_JUDGING_WORKERS=f'worker-01:{first},worker-02:{second}'),
        'problem-service': dict(shared, **db, SPRING_DATASOURCE_URL=jdbc + 'problem_test',
                                IDENTITY_PROBLEM_SECRET=problem_key, PROBLEM_CURSOR_SECRET=secrets.token_hex(40)),
        'api-gateway': dict(shared, IDENTITY_GATEWAY_SECRET=gateway_key,
                            IDENTITY_PEER_CERT=(folder / 'test.pem').as_uri(), SPRING_PROFILES_ACTIVE='integration')}
    processes = {n: start(stack, folder, n, ports[n], c, routes) for n, c in configs.items()}
    for name, proc in processes.items():
        for _ in range(150):
            if proc.poll() is not None:
                raise RuntimeError(name + ' failed to start')
            try:
                call(client, ports[name], '/actuator/health', {})
                break
            except URLError:
                time.sleep(1)
        else:
            raise RuntimeError(name + ' timeout')
        print('HTTPS ready', name, flush=True)
    seed(cid)
    sub.keys = json.loads(call(client, auth, '/internal/v1/jwks', {})[1])['keys']
    threading.Thread(target=sub.serve_forever, daemon=True).start()
    stack.callback(sub.shutdown)

    def grant(name, secret, scope, expected=200):
        basic = base64.b64encode(f'{name}:{secret}'.encode()).decode()
        status, raw, _ = call(client, auth, '/internal/v1/token', {'Authorization': 'Basic ' + basic},
                              ('grant_type=client_credentials&scope=' + scope).encode())
        check(status == expected, f'{scope}: {status}')
        print('grant', name, scope, status, flush=True)
        return json.loads(raw).get('access_token')

    for scope, aud in [('test-suite:verify', 'judging-service'), ('lease:inspect', 'submission-service')]:
        wrong = grant('problem-service', problem_key, scope)
        verify(wrong, sub.keys, 'problem-service', aud, scope)
    grant('judging-worker-01', second, 'test-suite:read', 401)
    grant('judging-worker-01', first, 'lease:inspect', 403)
    token = grant('judging-worker-01', first, 'test-suite:read')
    other = grant('judging-worker-02', second, 'test-suite:read')
    verify(token, sub.keys, 'judging-service', 'problem-service', 'test-suite:read')

    def run(label, expected, bearer=token, port=problem, lease=True, **changes):
        sub.worker = 'worker-02' if bearer == other else 'worker-01'
        sub.overrides = changes
        prior = sub.calls
        status, raw, headers = call(client, port, RUNNER, {'Authorization': 'Bearer ' + bearer})
        print(label, status, 'lease calls', sub.calls - prior, flush=True)
        check(status == expected and sub.calls - prior == int(lease), label)
        if status == 200:
            result = json.loads(raw)
            validate('RunnerTestSet', result)
            check(result['cases'][0]['input'] == MARKER and result['attemptId'] == 'attempt1'
                  and result['leaseGeneration'] == 2 and result['testSuiteVersionId'] == 'suite1'
                  and 'no-store' in headers.get('Cache-Control', ''), 'published suite')
        else:
            check(MARKER.encode() not in raw and b'"cases"' not in raw, 'restricted data')

    run('valid', 200)
    run('wrong worker', 409, other)
    run('mismatched worker in response', 409, workerId='worker-02')
    run('old generation', 409, leaseGeneration=1)
    run('expired', 409, expiresAt='2020-01-01T00:00:00Z')
    run('different suite', 409, testSuiteVersionId='suite2')
    run('different problem version', 409, problemVersionId='v2')
    run('different attempt', 409, attemptId='attempt2')
    run('wrong audience', 403, wrong, lease=False)
    run('invalid token', 401, 'invalid', lease=False)
    run('gateway', 404, port=gateway, lease=False)
    sub.shutdown()
    sub.server_close()
    run('submission offline', 503, lease=False)
    for name in ports:
        log = (folder / name).read_bytes()
        for value in (MARKER, token, other, first, second, problem_key):
            check(value.encode() not in log, 'sensitive log')
    print('All response checks passed')


if __name__ == '__main__':
    # On Windows the Oracle PATH shim starts a child JVM. Own the actual JVM for teardown.
    settings = subprocess.check_output(['java', '-XshowSettings:properties', '-version'],
                                       stderr=subprocess.STDOUT, text=True)
    home = next(line.split('=', 1)[1].strip() for line in settings.splitlines()
                if line.strip().startswith('java.home ='))
    JAVA = str(Path(home, 'bin', 'java.exe' if os.name == 'nt' else 'java'))
    with tempfile.TemporaryDirectory() as tmp, ExitStack() as resources:
        main(Path(tmp), resources)
    print('PASS: CC-66 HTTPS and teardown')
