"""Môi trường local CodeChallenging. Chỉ dùng trên máy phát triển với dữ liệu giả."""
import argparse
from contextlib import contextmanager, nullcontext
import base64
import json
import os
from pathlib import Path
import re
import secrets
import signal
import ssl
import sys
import socket
import subprocess as sp
import time
from xml.etree import ElementTree
from tempfile import NamedTemporaryFile
from urllib.error import HTTPError, URLError
from urllib.request import build_opener, HTTPSHandler, ProxyHandler, Request

HERE = Path(__file__).resolve().parent
BACKEND = HERE.parents[2] / 'backend'
BUILD = HERE / 'build'
ENV = HERE / '.env'
OPTIONAL_AUTH_SETTINGS = {
    'AUTH_EXTERNAL_SMTP_HOST', 'AUTH_EXTERNAL_SMTP_USERNAME',
    'AUTH_EXTERNAL_SMTP_PASSWORD', 'AUTH_EXTERNAL_SMTP_FROM',
    'AUTH_REQUESTS_PER_MINUTE', 'AUTH_GATEWAY_IP', 'AUTH_ORIGIN', 'AUTH_GOOGLE_CLIENT_ID', 'AUTH_GOOGLE_CLIENT_SECRET',
    'AUTH_GITHUB_CLIENT_ID', 'AUTH_GITHUB_CLIENT_SECRET',
}
OWNERS = ('auth', 'user', 'problem', 'submission', 'learning', 'ai_tutor')
SERVICES = ('discovery-server', 'auth-service', 'user-service', 'problem-service',
            'submission-service', 'judging-service', 'learning-service', 'api-gateway')
LEGACY_CREDENTIAL_KEYS = {
    'CC_PG_ADMIN': 'POSTGRES_SUPERUSER_PASSWORD',
    'CC_MQ_ADMIN': 'RABBITMQ_ADMIN_PASSWORD',
    'CC_PUBLISH': 'RABBITMQ_SUBMISSION_PUBLISHER_PASSWORD',
    'CC_CONSUME': 'RABBITMQ_JUDGING_CONSUMER_PASSWORD',
    **{'CC_DB_' + owner.upper(): owner.upper() + '_DATABASE_PASSWORD' for owner in OWNERS},
}
KEYS = tuple(LEGACY_CREDENTIAL_KEYS.values())
HTTP = build_opener(ProxyHandler({}))

def read_env(path):
    entries = [line for line in path.read_text(encoding='utf-8-sig').splitlines()
               if line.strip() and not line.lstrip().startswith('#')]
    if any('=' not in line for line in entries):
        raise SystemExit('Invalid local configuration line. Expected KEY=value.')
    values = dict(line.split('=', 1) for line in entries)
    if len(values) != len(entries):
        raise SystemExit('Duplicate variable names in local configuration.')
    return values


def write_private_file(path, lines):
    with NamedTemporaryFile(mode='w', encoding='utf-8', dir=path.parent,
                            prefix='.env.', delete=False) as credentials:
        temporary = Path(credentials.name)
        credentials.write('\n'.join(lines) + '\n')
    try:
        temporary.replace(path)
    finally:
        temporary.unlink(missing_ok=True)


def write_config(values):
    template = ENV.with_name('.env.example').read_text(encoding='utf-8')
    lines = [f'{key}={values[key]}' if key in values else line
             for line in template.splitlines() for key in [line.split('=', 1)[0]]]
    write_private_file(ENV, lines)


def config(create):
    template = read_env(ENV.with_name('.env.example'))
    if not ENV.exists() and not create:
        raise SystemExit('Run setup first')
    values = read_env(ENV) if ENV.exists() else {key: secrets.token_hex(48) for key in KEYS}
    previous = values.copy()
    values.pop('CC_JWT', None)
    for old, current in LEGACY_CREDENTIAL_KEYS.items():
        if old in values and current not in values:
            values[current] = values.pop(old)
    values = {**{key: value for key, value in template.items() if key not in KEYS}, **values}
    if 'GRAFANA_ADMIN_PASSWORD' in template and not values['GRAFANA_ADMIN_PASSWORD']:
        if not create:
            raise SystemExit('Run python platform_stack.py init-env first')
        values['GRAFANA_ADMIN_PASSWORD'] = secrets.token_hex(24)
    passwords = [values.get(key, '') for key in KEYS]
    if (set(values) != set(template) or len(set(passwords)) != len(KEYS)
            or not all(re.fullmatch('[a-f0-9]{96}', value) for value in passwords)):
        raise SystemExit('Invalid local .env. Restore the generated values.')
    ports = []
    for key, value in values.items():
        if key in OPTIONAL_AUTH_SETTINGS:
            continue
        if key == 'GRAFANA_ADMIN_PASSWORD':
            if not re.fullmatch(r'[A-Za-z0-9._@!%+=-]{16,128}', value) or value in passwords:
                raise SystemExit('Invalid or reused Grafana password. See observability/README.md')
        elif key.endswith('_PORT'):
            if not value.isascii() or not value.isdecimal() or not 1 <= int(value) <= 65535:
                raise SystemExit(f'Invalid local port: {key}')
            if key != 'AUTH_EXTERNAL_SMTP_PORT':
                ports.append(int(value))
        elif key.endswith('_HOST') or key == 'LOCAL_BIND_ADDRESS':
            if value != '127.0.0.1':
                raise SystemExit(f'{key} must use 127.0.0.1 for local development.')
        elif key not in KEYS:
            pattern = '[a-z_][a-z0-9_]{0,62}' if '_DATABASE_' in key else '[a-zA-Z0-9_][a-zA-Z0-9_.-]*'
            if not re.fullmatch(pattern, value):
                raise SystemExit(f'Invalid local name: {key}')
    if len(set(ports)) != len(ports):
        raise SystemExit('Local ports must be distinct.')
    if values.get('AUTH_SMTP_MODE', 'custom') not in ('mailpit', 'custom'):
        raise SystemExit('AUTH_SMTP_MODE must be mailpit or custom.')
    if values.get('AUTH_EXTERNAL_SMTP_AUTH', 'true') not in ('true', 'false'):
        raise SystemExit('AUTH_EXTERNAL_SMTP_AUTH must be true or false.')
    if not ENV.exists() or values != previous:
        if not create:
            raise SystemExit('Run setup to update .env.')
        write_config(values)
    return values


def service_ports():
    return {name: int(cfg[name.upper().replace('-', '_') + '_PORT']) for name in SERVICES}


def database_identity(owner):
    prefix = owner.upper() + '_DATABASE_'
    return cfg[prefix + 'USERNAME'], cfg[prefix + 'NAME']


def compose(*args, **kwargs):
    env = {k: v for k, v in os.environ.items() if k not in cfg}
    return sp.run(['docker', 'compose', '--env-file', str(ENV),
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
    token = base64.b64encode((cfg['RABBITMQ_ADMIN_USERNAME'] + ':' + cfg['RABBITMQ_ADMIN_PASSWORD']).encode()).decode()
    req = Request(f"http://{cfg['RABBITMQ_HOST']}:{cfg['RABBITMQ_MANAGEMENT_PORT']}/api/" + path, json.dumps(body).encode(),
                  {'Authorization': 'Basic ' + token, 'Content-Type': 'application/json'}, method=method)
    with HTTP.open(req, timeout=5) as response:
        return response.status


def setup():
    compose('up', '-d', '--wait', '--wait-timeout', '150', check=True)
    for owner in OWNERS:
        role, db = database_identity(owner)
        password = cfg[owner.upper() + '_DATABASE_PASSWORD']
        sql(cfg['POSTGRES_SUPERUSER_USERNAME'], 'postgres', cfg['POSTGRES_SUPERUSER_PASSWORD'], rf"""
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
        if owner in ('auth', 'user', 'problem'):
            sql(cfg['POSTGRES_SUPERUSER_USERNAME'], db, cfg['POSTGRES_SUPERUSER_PASSWORD'],
                f'CREATE SCHEMA IF NOT EXISTS {owner}_v1 AUTHORIZATION {role};')
    sql(cfg['POSTGRES_SUPERUSER_USERNAME'], 'postgres', cfg['POSTGRES_SUPERUSER_PASSWORD'],
        'REVOKE CONNECT ON DATABASE postgres, template1 FROM PUBLIC;')
    vhost = cfg['RABBITMQ_VHOST']
    exchange = cfg['RABBITMQ_SUBMISSION_EXCHANGE']
    queue = cfg['RABBITMQ_JUDGING_QUEUE']
    for user, key, write, read in [
            (cfg['RABBITMQ_SUBMISSION_PUBLISHER_USERNAME'], 'RABBITMQ_SUBMISSION_PUBLISHER_PASSWORD', '^' + re.escape(exchange) + '$', '^$'),
            (cfg['RABBITMQ_JUDGING_CONSUMER_USERNAME'], 'RABBITMQ_JUDGING_CONSUMER_PASSWORD', '^$', '^' + re.escape(queue) + '$')]:
        broker('PUT', 'users/' + user, {'password': cfg[key], 'tags': ''})
        broker('PUT', f'permissions/{vhost}/{user}', {'configure': '^$', 'write': write, 'read': read})
    broker('PUT', f'exchanges/{vhost}/{exchange}', {'type': 'direct', 'durable': True})
    broker('PUT', f'queues/{vhost}/{queue}', {'durable': True})
    broker('POST', f'bindings/{vhost}/e/{exchange}/q/{queue}', {'routing_key': cfg['RABBITMQ_DIAGNOSTIC_ROUTING_KEY']})
    print('Ready: 6 databases and local AMQP probe')


def service_settings(name):
    owner = name.split('-')[0]
    host = cfg['LOCAL_BIND_ADDRESS']
    ports = service_ports()
    env = dict(SPRING_PROFILES_ACTIVE='local', SERVER_ADDRESS=host, SERVER_PORT=str(ports[name]))
    if os.environ.get('CC_OBSERVE') == '1':
        env['SPRING_PROFILES_ACTIVE'] = 'local,observe'
    if name != 'discovery-server':
        env['EUREKA_URL'] = f"https://{host}:{ports['discovery-server']}/eureka/"
    if owner in OWNERS:
        username, database = database_identity(owner)
        env.update(SPRING_DATASOURCE_USERNAME=username, SPRING_DATASOURCE_PASSWORD=cfg[owner.upper() + '_DATABASE_PASSWORD'],
                   SPRING_DATASOURCE_URL=f"jdbc:postgresql://{cfg['POSTGRES_HOST']}:{cfg['POSTGRES_PORT']}/{database}")
    if owner in ('submission', 'judging'):
        prefix = ('RABBITMQ_SUBMISSION_PUBLISHER_' if owner == 'submission'
                  else 'RABBITMQ_JUDGING_CONSUMER_')
        env.update(SPRING_RABBITMQ_USERNAME=cfg[prefix + 'USERNAME'], SPRING_RABBITMQ_PASSWORD=cfg[prefix + 'PASSWORD'],
                   SPRING_RABBITMQ_PORT=cfg['RABBITMQ_AMQP_PORT'],
                   SPRING_RABBITMQ_HOST=cfg['RABBITMQ_HOST'], SPRING_RABBITMQ_VIRTUAL_HOST=cfg['RABBITMQ_VHOST'])
    return env


def service_env(name):
    env = {k: v for k, v in os.environ.items() if not k.startswith(
        ('CC_', 'AUTH_', 'SPRING_', 'JWT_', 'DB_', 'AMQP_', 'EUREKA_', 'SERVER_', 'MANAGEMENT_', 'GRAFANA_', 'GF_'))}
    return {**env, **service_settings(name)}


def auth_runtime_env(env):
    for key in OPTIONAL_AUTH_SETTINGS:
        if not key.startswith('AUTH_EXTERNAL_') and cfg.get(key):
            env[key] = cfg[key]
    if cfg['AUTH_SMTP_MODE'] == 'mailpit':
        env.update(SPRING_MAIL_HOST=cfg['MAILPIT_HOST'], SPRING_MAIL_PORT=cfg['MAILPIT_SMTP_PORT'],
                   AUTH_SMTP_STARTTLS='false', AUTH_SMTP_AUTH='false')
    elif cfg.get('AUTH_EXTERNAL_SMTP_HOST'):
        env.update(SPRING_MAIL_HOST=cfg['AUTH_EXTERNAL_SMTP_HOST'],
                   SPRING_MAIL_PORT=cfg['AUTH_EXTERNAL_SMTP_PORT'],
                   AUTH_SMTP_STARTTLS='true', AUTH_SMTP_AUTH=cfg['AUTH_EXTERNAL_SMTP_AUTH'])
        for suffix, target in (('USERNAME', 'SPRING_MAIL_USERNAME'), ('PASSWORD', 'SPRING_MAIL_PASSWORD'),
                               ('FROM', 'AUTH_SMTP_FROM')):
            if cfg.get('AUTH_EXTERNAL_SMTP_' + suffix):
                env[target] = cfg['AUTH_EXTERNAL_SMTP_' + suffix]


def init_service_env_files():
    for name in SERVICES:
        path = BACKEND / name / '.env.local'
        if path.exists():
            continue
        settings = service_settings(name)
        if name == 'auth-service':
            auth_runtime_env(settings)
        template = path.with_name('.env.local.example').read_text(encoding='utf-8')
        lines = []
        for line in template.splitlines():
            key = line.split('=', 1)[0]
            lines.append(f'{key}={settings[key]}' if key in settings else line)
        write_private_file(path, lines)


@contextmanager
def test_database(env, database):
    """Use a separate disposable database for each module with integration tests."""
    password = secrets.token_hex(48)
    container = sp.check_output([
        'docker', 'run', '--rm', '-d', '-p', '127.0.0.1::5432',
        '-e', 'POSTGRES_PASSWORD', '-e', f'POSTGRES_DB={database}', 'postgres:16',
    ], env={**os.environ, 'POSTGRES_PASSWORD': password}, text=True).strip()
    try:
        port = sp.check_output(['docker', 'port', container, '5432/tcp'], text=True)
        port = int(port.strip().rsplit(':', 1)[-1])
        env.update(SPRING_DATASOURCE_USERNAME='postgres', SPRING_DATASOURCE_PASSWORD=password,
                   SPRING_DATASOURCE_URL=f'jdbc:postgresql://127.0.0.1:{port}/{database}')
        for _ in range(60):
            if sp.run(['docker', 'exec', container, 'pg_isready', '-q',
                       '-h', '127.0.0.1', '-U', 'postgres', '-d', database]).returncode == 0:
                break
            time.sleep(1)
        else:
            raise SystemExit(f'{database} not ready')
        yield
    finally:
        sp.run(['docker', 'stop', container], check=True, stdout=sp.DEVNULL)


def require_catalog_tests(folder):
    reports = list((folder / 'target/surefire-reports').glob('TEST-*.CatalogTests.xml'))
    if len(reports) != 1:
        raise SystemExit('Missing CatalogTests report')
    suite = ElementTree.parse(reports[0]).getroot()
    if int(suite.attrib['tests']) == 0 or any(int(suite.attrib[k]) for k in ('errors', 'failures', 'skipped')):
        raise SystemExit('Missing, failed or skipped catalog tests')


def build():
    if running():
        raise SystemExit("Stop local services before replacing jars")
    for name in SERVICES:
        folder = BACKEND / name
        cmd = [str(folder / 'mvnw.cmd')] if os.name == 'nt' else ['sh', 'mvnw']
        env = service_env(name)
        env['SPRING_PROFILES_ACTIVE'] = 'test'
        if name != 'discovery-server':
            env['EUREKA_CLIENT_ENABLED'] = 'false'
        print('Maven verify', name, flush=True)
        db = {'auth-service': 'auth_test', 'problem-service': 'problem_test', 'learning-service': 'learning_test'}.get(name)
        database = test_database(env, db) if db else nullcontext()
        with database, (BUILD / (name + '-verify.log')).open('w') as out:
            result = sp.run(cmd + ['-B', 'clean', 'verify'], cwd=folder, env=env,
                            stdout=out, stderr=sp.STDOUT)
        if result.returncode:
            raise SystemExit(f'See build/{name}-verify.log')
        if name == 'problem-service':
            require_catalog_tests(folder)


def http(port, path='/actuator/health', method='GET'):
    ca = BACKEND / 'build/tls/ca.pem'
    if not ca.is_file():
        return 0, {}
    client = build_opener(ProxyHandler({}), HTTPSHandler(context=ssl.create_default_context(cafile=str(ca))))
    req = Request(f"https://{cfg['LOCAL_BIND_ADDRESS']}:{port}{path}", headers={'Accept': 'application/json'}, method=method)
    try:
        with client.open(req, timeout=4) as response:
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
    ports = service_ports()
    _, data = http(ports['discovery-server'], '/eureka/apps')
    apps = data.get('applications', {}).get('application', [])
    online = {app['name'].lower() for app in apps for instance in app['instance']
              if instance['status'] == 'UP' and str(instance.get('securePort', {}).get('@enabled')).lower() == 'true'
              and int(instance['securePort'].get('$', -1)) == ports.get(app['name'].lower())}
    return online == set(ports) - {'discovery-server'}


def running():
    # jps verifies a launcher-specific random marker before any PID is used.
    output = sp.check_output(['jps', '-lv'], text=True, errors='replace')
    services = {}
    for name in SERVICES:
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


def runtime_tls():
    sys.path.insert(0, str(BACKEND.parent / 'scripts'))
    from platform_env import TLS, setup as configure_tls
    init_service_env_files()
    if not TLS.exists():
        configure_tls()
    values = {}
    for name in SERVICES:
        env = read_env(BACKEND / name / '.env.local')
        values[name] = {k: v for k, v in env.items() if k.startswith(
            ('SERVER_SSL_', 'EUREKA_CLIENT_TLS_', 'IDENTITY_', 'PROBLEM_CURSOR_', 'LEARNING_RESPONSE_'))}
    return values


def start():
    existing = running()
    if existing:
        raise SystemExit('Stop the running local services first')
    for name, port in service_ports().items():
        check_port(port)
        if len(list((BACKEND / name / 'target').glob(name + '-*.jar'))) != 1:
            raise SystemExit('Run build first: ' + name)
    tls_settings = runtime_tls()
    for name, port in service_ports().items():
        folder = BACKEND / name
        jar, = (folder / 'target').glob(name + '-*.jar')
        marker = secrets.token_hex(16)
        (BUILD / (name + '.id')).write_text(marker)
        env = service_env(name)
        env.update(tls_settings[name])
        if name == 'auth-service':
            auth_runtime_env(env)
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
    wait(registered, f'Eureka {len(SERVICES) - 1} services')
    wait(lambda: up(service_ports()['api-gateway'], '/local/problem-health'), 'Gateway -> Problem')


def stop():
    for name, pid in reversed(list(running().items())):
        print('Stopping', name)
        os.kill(pid, signal.SIGTERM)
    wait(lambda: not running(), 'JVM stopped', 60)


def require(ok, label):
    if not ok:
        raise SystemExit('FAILED: ' + label)
    print('OK', label)


def smoke():
    gateway_port = service_ports()['api-gateway']
    auth_port = service_ports()['auth-service']
    for name, port in service_ports().items():
        require(up(port), name)
    for method, path in [('POST', '/actuator/health'), ('GET', '/actuator/env'), ('GET', '/auth/logout')]:
        require(http(auth_port, path, method)[0] in (401, 403), 'Auth protected ' + method + ' ' + path)
    require(registered(), 'Eureka 6/6')
    require(up(gateway_port, '/local/problem-health'), 'Gateway -> Problem')
    for path in ['/internal/v1/problem/test', '/api/v1/admin/test', '/actuator/gateway/routes',
                 '/api/problems/1/test-cases', '/internal/v1/introspect']:
        require(http(gateway_port, path)[0] == 404, 'No public route ' + path)
    require(http(gateway_port, '/api/v1/problems')[0] == 200, 'Gateway -> Problem catalog')
    require(http(gateway_port, '/local/problem-health', 'POST')[0] == 404, 'Probe GET only')
    code = http(gateway_port, '/api/auth/login', 'POST')[0]
    require(code == 404, 'No legacy login route')
    require(http(gateway_port, '/api/v1/auth/sessions')[0] == 401, 'Gateway -> Auth rejects missing bearer')
    require(http(auth_port, '/api/v1/auth/sessions')[0] == 401, 'Auth rejects missing bearer')
    check_databases()
    from probe import check_amqp
    check_amqp(cfg)


def check_databases():
    for owner in OWNERS:
        role, db = database_identity(owner)
        pwd = cfg[owner.upper() + '_DATABASE_PASSWORD']
        result = sql(role, db, pwd, """
BEGIN;
CREATE TABLE public.local_database_probe (id integer);
INSERT INTO public.local_database_probe VALUES (1);
SELECT id FROM public.local_database_probe;
ROLLBACK;
""")
        require(result == '1', 'Synthetic write/read + rollback ' + db)
        for other in OWNERS:
            if other != owner:
                sql(role, database_identity(other)[1], pwd, 'SELECT 1;', deny=True)
        print('OK 5 cross-database denials for', role)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('action', choices=['setup', 'init-env', 'init-service-env', 'build', 'start', 'status', 'smoke', 'stop'])
    args = parser.parse_args()
    BUILD.mkdir(exist_ok=True)
    cfg = config(args.action in ('setup', 'init-env'))
    if args.action == 'init-env':
        print('Platform .env ready')
    elif args.action == 'setup':
        setup()
    elif args.action == 'init-service-env':
        init_service_env_files()
        sys.path.insert(0, str(BACKEND.parent / 'scripts'))
        import platform_env
        if not platform_env.TLS.exists():
            platform_env.setup()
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
        for name, port in service_ports().items():
            print(name, port, 'UP' if up(port) else 'DOWN')
        print('Eureka complete:', registered())
