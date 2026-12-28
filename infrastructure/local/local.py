"""CC-56. Chỉ dùng trên máy phát triển với dữ liệu giả."""
import argparse
from contextlib import contextmanager, nullcontext
import base64
import json
import os
from pathlib import Path
import re
import secrets
import signal
import socket
import subprocess as sp
import time
from urllib.error import HTTPError, URLError
from urllib.request import build_opener, ProxyHandler, Request

HERE = Path(__file__).resolve().parent
BACKEND = HERE.parents[1] / 'backend'
BUILD = HERE / 'build'
ENV = HERE / '.env'
OWNERS = ('auth', 'user', 'problem', 'submission', 'learning', 'ai_tutor')
PORTS = {'discovery-server': 8761, 'auth-service': 8081, 'user-service': 8082,
         'problem-service': 8083, 'submission-service': 8084, 'judging-service': 8085,
         'api-gateway': 8080}
KEYS = ['CC_PG_ADMIN', 'CC_MQ_ADMIN', 'CC_PUBLISH', 'CC_CONSUME',
        *['CC_DB_' + owner.upper() for owner in OWNERS]]
HTTP = build_opener(ProxyHandler({}))
VHOST = 'cc-local'
EXCHANGE = 'cc.local.probe'
QUEUE = 'cc.local.probe.jobs'


def config(create):
    if create and not ENV.exists():
        with open(ENV, 'x', opener=lambda path, flags: os.open(path, flags, 0o600)) as f:
            for key in KEYS:
                print(key, secrets.token_hex(48), sep='=', file=f)
    if not ENV.exists():
        raise SystemExit('Run setup first')
    values = dict(line.split('=', 1) for line in ENV.read_text().splitlines() if line)
    values.pop('CC_JWT', None)  # Accept .env created by CC-56.
    if set(values) != set(KEYS) or len(set(values.values())) != len(KEYS) or not all(
            re.fullmatch('[a-f0-9]{96}', value) for value in values.values()):
        raise SystemExit('Invalid local .env. Restore the generated values.')
    return values


def compose(*args, **kwargs):
    env = {k: v for k, v in os.environ.items() if k not in KEYS}
    return sp.run(['docker', 'compose', '-p', 'cc56-local', '--env-file', str(ENV),
                   '-f', str(HERE / 'compose.yml'), *args], env=env, text=True, **kwargs)


def sql(role, database, password, query, deny=False):
    # stdin keeps passwords out of process arguments. Values are generated hex only.
    result = compose('exec', '-T', 'postgres', 'sh', '-ec',
                     'read -r PGPASSWORD; export PGPASSWORD; exec psql -XAtq -v ON_ERROR_STOP=1 -h 127.0.0.1 -U "$1" -d "$2"',
                     'psql', role, database, input=password + '\n' + query + '\n', capture_output=True)
    if deny:
        if not result.returncode or 'permission denied for database' not in result.stderr:
            raise RuntimeError(f'Expected CONNECT denial: {role} -> {database}')
    elif result.returncode:
        raise RuntimeError(f'Postgres failed: {role} -> {database}. Check local credentials and DB readiness.')
    return result.stdout.strip()


def broker(method, path, body):
    token = base64.b64encode(('cc_admin:' + cfg['CC_MQ_ADMIN']).encode()).decode()
    req = Request('http://127.0.0.1:15674/api/' + path, json.dumps(body).encode(),
                  {'Authorization': 'Basic ' + token, 'Content-Type': 'application/json'}, method=method)
    with HTTP.open(req, timeout=5) as response:
        return response.status


def setup():
    compose('up', '-d', '--wait', '--wait-timeout', '150', check=True)
    for owner in OWNERS:
        role, db = owner + '_app', owner + '_db'
        password = cfg['CC_DB_' + owner.upper()]
        sql('postgres', 'postgres', cfg['CC_PG_ADMIN'], rf"""
SELECT 'CREATE ROLE {role} LOGIN' WHERE NOT EXISTS
 (SELECT FROM pg_roles WHERE rolname='{role}') \gexec
ALTER ROLE {role} LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION PASSWORD '{password}';
SELECT 'CREATE DATABASE {db}' WHERE NOT EXISTS
 (SELECT FROM pg_database WHERE datname='{db}') \gexec
REVOKE ALL ON DATABASE {db} FROM PUBLIC;
GRANT CONNECT ON DATABASE {db} TO {role};
\connect {db}
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT CREATE, USAGE ON SCHEMA public TO {role};
""")
        if owner == 'auth':
            sql('postgres', db, cfg['CC_PG_ADMIN'],
                'CREATE SCHEMA IF NOT EXISTS auth_v1 AUTHORIZATION auth_app;')
    sql('postgres', 'postgres', cfg['CC_PG_ADMIN'],
        'REVOKE CONNECT ON DATABASE postgres, template1 FROM PUBLIC;')
    for user, key, write, read in [
            ('submission', 'CC_PUBLISH', r'^cc\.local\.probe$', '^$'),
            ('judging', 'CC_CONSUME', '^$', r'^cc\.local\.probe\.jobs$')]:
        broker('PUT', 'users/' + user, {'password': cfg[key], 'tags': ''})
        broker('PUT', f'permissions/{VHOST}/{user}', {'configure': '^$', 'write': write, 'read': read})
    broker('PUT', f'exchanges/{VHOST}/{EXCHANGE}', {'type': 'direct', 'durable': True})
    broker('PUT', f'queues/{VHOST}/{QUEUE}', {'durable': True})
    broker('POST', f'bindings/{VHOST}/e/{EXCHANGE}/q/{QUEUE}', {'routing_key': 'probe'})
    print('Ready: 6 databases and local AMQP probe')


def service_env(name):
    owner = name.split('-')[0]
    env = {k: v for k, v in os.environ.items() if not k.startswith(
        ('CC_', 'SPRING_', 'JWT_', 'DB_', 'AMQP_', 'EUREKA_', 'SERVER_', 'MANAGEMENT_'))}
    env['SPRING_PROFILES_ACTIVE'] = 'local'
    if owner in OWNERS:
        env.update(DB_USERNAME=owner + '_app', DB_PASSWORD=cfg['CC_DB_' + owner.upper()],
                   SPRING_DATASOURCE_URL=f'jdbc:postgresql://127.0.0.1:15432/{owner}_db')
    if owner in ('submission', 'judging'):
        env.update(AMQP_USER=owner, AMQP_PASSWORD=cfg['CC_PUBLISH' if owner == 'submission' else 'CC_CONSUME'],
                   SPRING_RABBITMQ_PORT='15673', SPRING_RABBITMQ_HOST='127.0.0.1')
    return env


@contextmanager
def auth_test_database(env):
    """Run Auth tests on a disposable DB, never against the local account store."""
    password = secrets.token_hex(48)
    container = sp.check_output([
        'docker', 'run', '--rm', '-d', '-p', '127.0.0.1::5432',
        '-e', 'POSTGRES_PASSWORD', '-e', 'POSTGRES_DB=auth_test', 'postgres:16',
    ], env={**os.environ, 'POSTGRES_PASSWORD': password}, text=True).strip()
    try:
        port = sp.check_output(['docker', 'port', container, '5432/tcp'], text=True)
        port = int(port.strip().rsplit(':', 1)[-1])
        env.update(DB_USERNAME='postgres', DB_PASSWORD=password,
                   SPRING_DATASOURCE_URL=f'jdbc:postgresql://127.0.0.1:{port}/auth_test')
        for _ in range(60):
            if sp.run(['docker', 'exec', container, 'pg_isready', '-q',
                       '-h', '127.0.0.1', '-U', 'postgres', '-d', 'auth_test']).returncode == 0:
                break
            time.sleep(1)
        else:
            raise SystemExit('Auth test database not ready')
        yield
    finally:
        sp.run(['docker', 'stop', container], check=True, stdout=sp.DEVNULL)


def build():
    if running():
        raise SystemExit("Stop CC-56 before replacing jars")
    for name in PORTS:
        folder = BACKEND / name
        cmd = [str(folder / 'mvnw.cmd')] if os.name == 'nt' else ['sh', 'mvnw']
        env = service_env(name)
        if name != 'discovery-server':
            env['EUREKA_CLIENT_ENABLED'] = 'false'
        print('Maven verify', name, flush=True)
        database = auth_test_database(env) if name == 'auth-service' else nullcontext()
        with database, (BUILD / (name + '-verify.log')).open('w') as out:
            result = sp.run(cmd + ['-B', 'clean', 'verify'], cwd=folder, env=env,
                            stdout=out, stderr=sp.STDOUT)
        if result.returncode:
            raise SystemExit(f'See build/{name}-verify.log')


def http(port, path='/actuator/health', method='GET'):
    req = Request(f'http://127.0.0.1:{port}{path}', headers={'Accept': 'application/json'}, method=method)
    try:
        with HTTP.open(req, timeout=4) as response:
            return response.status, json.load(response)
    except HTTPError as err:
        return err.code, {}
    except (URLError, TimeoutError, ConnectionError):
        return 0, {}


def up(port, path='/actuator/health'):
    code, data = http(port, path)
    return code == 200 and data.get('status') == 'UP'


def wait(check, description, seconds=150):
    deadline = time.monotonic() + seconds
    while not check():
        if time.monotonic() > deadline:
            raise SystemExit('Timeout: ' + description + '. Check build/*.log')
        time.sleep(2)
    print('OK', description, flush=True)


def registered():
    _, data = http(8761, '/eureka/apps')
    apps = data.get('applications', {}).get('application', [])
    online = {app['name'].lower() for app in apps for instance in app['instance']
              if instance['status'] == 'UP' and int(instance['port']['$']) == PORTS.get(app['name'].lower())}
    return online == set(PORTS) - {'discovery-server'}


def running():
    # jps verifies a launcher-specific random marker before any PID is used.
    output = sp.check_output(['jps', '-lv'], text=True, errors='replace')
    services = {}
    for name in PORTS:
        marker = BUILD / (name + '.id')
        if marker.exists():
            tag = '-Dcc.local=' + marker.read_text().strip()
            for line in output.splitlines():
                if tag in line.split() and (name + '-') in line:
                    services[name] = int(line.split()[0])
    return services


def check_port(port):
    with socket.socket() as probe:
        # POSIX can reuse TIME_WAIT. On Windows reuse may mask a live listener.
        if os.name == 'posix':
            probe.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        probe.bind(('127.0.0.1', port))


def start():
    existing = running()
    if existing:
        raise SystemExit('Stop the running CC-56 services first')
    for name, port in PORTS.items():
        check_port(port)
        if len(list((BACKEND / name / 'target').glob(name + '-*.jar'))) != 1:
            raise SystemExit('Run build first: ' + name)
    compose('up', '-d', '--wait', '--wait-timeout', '150', check=True)
    for name, port in PORTS.items():
        folder = BACKEND / name
        jar, = (folder / 'target').glob(name + '-*.jar')
        marker = secrets.token_hex(16)
        (BUILD / (name + '.id')).write_text(marker)
        env = service_env(name)
        with (BUILD / (name + '.log')).open('w') as out:
            proc = sp.Popen(['java', '-Xms32m', '-Xmx192m', '-XX:ActiveProcessorCount=2',
                             '-XX:+UseSerialGC', '-XX:TieredStopAtLevel=1', '-Dcc.local=' + marker,
                             '-jar', str(jar)], cwd=folder, env=env, stdout=out, stderr=sp.STDOUT,
                            stdin=sp.DEVNULL, start_new_session=os.name != 'nt',
                            creationflags=sp.CREATE_NO_WINDOW if os.name == 'nt' else 0)

        def ready():
            if proc.poll() is not None:
                raise SystemExit(f'Check build/{name}.log')
            return up(port)

        wait(ready, name)
    wait(registered, 'Eureka 6/6')
    wait(lambda: up(8080, '/local/problem-health'), 'Gateway -> Problem')


def stop():
    for name, pid in reversed(list(running().items())):
        print('Stopping', name)
        os.kill(pid, signal.SIGTERM)
    wait(lambda: not running(), 'JVM stopped', 60)
    compose('stop', check=True)


def require(ok, label):
    if not ok:
        raise SystemExit('FAILED: ' + label)
    print('OK', label)


def smoke():
    for name, port in PORTS.items():
        require(up(port), name)
    for method, path in [('POST', '/actuator/health'), ('GET', '/actuator/env'), ('GET', '/auth/logout')]:
        require(http(8081, path, method)[0] in (401, 403), 'Auth protected ' + method + ' ' + path)
    require(registered(), 'Eureka 6/6')
    require(up(8080, '/local/problem-health'), 'Gateway -> Problem')
    for path in ['/internal/v1/problem/test', '/api/v1/admin/test', '/actuator/gateway/routes',
                 '/api/v1/problems', '/api/problems/1/test-cases', '/api/v1/auth/sessions']:
        require(http(8080, path)[0] == 404, 'No public route ' + path)
    require(http(8080, '/local/problem-health', 'POST')[0] == 404, 'Probe GET only')
    code = http(8080, '/api/auth/login', 'POST')[0]
    require(code == 404, 'No legacy login route')
    require(http(8081, '/api/v1/auth/sessions')[0] == 401, 'Auth rejects missing bearer')
    check_databases()
    from probe import check_amqp
    check_amqp(cfg)


def check_databases():
    for owner in OWNERS:
        role, db = owner + '_app', owner + '_db'
        pwd = cfg['CC_DB_' + owner.upper()]
        result = sql(role, db, pwd, """
BEGIN;
CREATE TABLE public.cc56_probe (id integer);
INSERT INTO public.cc56_probe VALUES (56);
SELECT id FROM public.cc56_probe;
ROLLBACK;
""")
        require(result == '56', 'Synthetic write/read + rollback ' + db)
        for other in OWNERS:
            if other != owner:
                sql(role, other + '_db', pwd, 'SELECT 1;', deny=True)
        print('OK 5 cross-database denials for', role)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('action', choices=['setup', 'build', 'start', 'status', 'smoke', 'stop'])
    args = parser.parse_args()
    BUILD.mkdir(exist_ok=True)
    cfg = config(args.action == 'setup')
    if args.action == 'setup':
        setup()
    elif args.action == 'build':
        build()
    elif args.action == 'start':
        start()
    elif args.action == 'smoke':
        smoke()
    elif args.action == 'stop':
        stop()
    else:
        compose('ps', check=True)
        for name, port in PORTS.items():
            print(name, port, 'UP' if up(port) else 'DOWN')
        print('Eureka complete:', registered())
