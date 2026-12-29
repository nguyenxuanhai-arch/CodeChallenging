"""Regression tests for local startup port checks. No JVM or Docker needed."""
import errno
import os
import socket
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import platform_stack as local
from platform_stack import check_port


class CatalogReportTest(unittest.TestCase):
    def test_build_requires_executed_catalog_tests(self):
        with TemporaryDirectory() as directory:
            root = Path(directory)
            reports = root / 'target/surefire-reports'
            reports.mkdir(parents=True)
            with self.assertRaises(SystemExit):
                local.require_catalog_tests(root)
            for tests, skipped in [(0, 0), (2, 1), (2, 0)]:
                (reports / 'TEST-example.CatalogTests.xml').write_text(
                    f'<testsuite tests="{tests}" skipped="{skipped}" failures="0" errors="0"/>', encoding='utf-8')
                if not tests or skipped:
                    with self.assertRaises(SystemExit):
                        local.require_catalog_tests(root)
                else:
                    local.require_catalog_tests(root)


class CredentialConfigTest(unittest.TestCase):
    def test_service_env_is_initialized_once_and_scopes_credentials(self):
        with TemporaryDirectory() as directory:
            root = Path(directory)
            env = root / '.env'
            env.with_name('.env.example').write_text(
                local.ENV.with_name('.env.example').read_text(encoding='utf-8'), encoding='utf-8')
            with patch.object(local, 'ENV', env):
                cfg = local.config(create=True)
            for name in local.SERVICES:
                service = root / name
                service.mkdir()
                sample = (local.BACKEND / name / '.env.local.example').read_text(encoding='utf-8')
                (service / '.env.local.example').write_text(sample, encoding='utf-8')
            with patch.object(local, 'cfg', cfg, create=True), patch.object(local, 'BACKEND', root):
                local.init_service_env_files()
                for name in local.SERVICES:
                    actual = local.read_env(root / name / '.env.local')
                    expected = local.service_settings(name)
                    if name == 'auth-service':
                        local.auth_runtime_env(expected)
                    self.assertEqual({key: actual[key] for key in expected}, expected)
                    self.assertNotIn('POSTGRES_SUPERUSER_PASSWORD', actual)
                    self.assertNotIn('RABBITMQ_ADMIN_PASSWORD', actual)
                path = root / 'api-gateway' / '.env.local'
                updated = path.read_text(encoding='utf-8').replace('SERVER_PORT=8080', 'SERVER_PORT=18080')
                path.write_text(updated, encoding='utf-8')
                local.init_service_env_files()
                self.assertEqual(local.read_env(path)['SERVER_PORT'], '18080')
                self.assertEqual(local.service_settings('api-gateway')['SERVER_PORT'], '8080')

    def test_registry_requires_secure_port_for_every_client(self):
        ports = {name: 9000 + i for i, name in enumerate(local.SERVICES)}
        apps = [{"name": name.upper(), "instance": [{"status": "UP",
                 "port": {"$": port, "@enabled": "false"},
                 "securePort": {"$": port, "@enabled": "true"}}]}
                for name, port in ports.items() if name != 'discovery-server']
        with patch.object(local, 'service_ports', return_value=ports), patch.object(
                local, 'http', return_value=(200, {"applications": {"application": apps}})):
            self.assertTrue(local.registered())
            apps[0]["instance"][0]["securePort"]["@enabled"] = "false"
            self.assertFalse(local.registered())
            apps[0]["instance"][0].pop("securePort")
            self.assertFalse(local.registered())

    def test_auth_mail_configuration(self):
        settings = {'AUTH_SMTP_MODE': 'mailpit', 'MAILPIT_HOST': '127.0.0.1',
                    'MAILPIT_SMTP_PORT': '11025'}
        env = {}
        with patch.object(local, 'cfg', settings, create=True):
            local.auth_runtime_env(env)
        self.assertEqual((env['SPRING_MAIL_HOST'], env['SPRING_MAIL_PORT']), ('127.0.0.1', '11025'))
        self.assertEqual(env['AUTH_SMTP_STARTTLS'], 'false')
        custom = {}
        with patch.object(local, 'cfg', settings | {
            'AUTH_SMTP_MODE': 'custom', 'AUTH_EXTERNAL_SMTP_HOST': 'test.example.invalid',
            'AUTH_EXTERNAL_SMTP_PORT': '587', 'AUTH_EXTERNAL_SMTP_AUTH': 'true',
        }, create=True):
            local.auth_runtime_env(custom)
        self.assertEqual(custom['AUTH_SMTP_STARTTLS'], 'true')
        self.assertEqual(custom['SPRING_MAIL_HOST'], 'test.example.invalid')

    def test_setup_adds_connection_settings_and_launcher_uses_them(self):
        with TemporaryDirectory() as directory:
            env = Path(directory) / '.env'
            template = local.ENV.with_name('.env.example').read_text(encoding='utf-8')
            env.with_name('.env.example').write_text(template, encoding='utf-8')
            passwords = {key: format(index, '096x') for index, key in enumerate(local.KEYS, 1)}
            overrides = {'POSTGRES_PORT': '25432', 'DISCOVERY_SERVER_PORT': '18761',
                         'AUTH_SERVICE_PORT': '18081', 'AUTH_DATABASE_USERNAME': 'auth_dev',
                         'AUTH_DATABASE_NAME': 'auth_local'}
            env.write_text('\n'.join(f'{key}={value}' for key, value in (passwords | overrides).items()),
                           encoding='utf-8')
            with patch.object(local, 'ENV', env):
                settings = local.config(create=True)
                self.assertEqual(local.config(create=False), settings)
            self.assertEqual({key: settings[key] for key in passwords}, passwords)
            with patch.object(local, 'cfg', settings, create=True):
                auth = local.service_env('auth-service')
            self.assertEqual(auth['SPRING_DATASOURCE_USERNAME'], 'auth_dev')
            self.assertEqual(auth['SPRING_DATASOURCE_URL'], 'jdbc:postgresql://127.0.0.1:25432/auth_local')
            self.assertEqual(auth['SERVER_PORT'], '18081')
            self.assertEqual(auth['EUREKA_URL'], 'https://127.0.0.1:18761/eureka/')

    def test_grafana_credentials(self):
        with TemporaryDirectory() as directory:
            env = Path(directory) / '.env'
            env.with_name('.env.example').write_bytes(local.ENV.with_name('.env.example').read_bytes())
            with patch.object(local, 'ENV', env):
                first = local.config(True)
                self.assertEqual(len(first['GRAFANA_ADMIN_PASSWORD']), 48)
                self.assertEqual(first, local.config(True))
                first['GRAFANA_ADMIN_USERNAME'] = 'monitor'
                local.write_config(first)
                self.assertEqual(local.config(False), first)
                first['GRAFANA_ADMIN_PASSWORD'] = 'short'
                local.write_config(first)
                with self.assertRaises(SystemExit):
                    local.config(True)

    def test_setup_migrates_existing_passwords(self):
        with TemporaryDirectory() as directory:
            env = Path(directory) / '.env'
            env.with_name('.env.example').write_text(
                '# Local credentials\n' + '\n'.join(key + '=' for key in local.KEYS),
                encoding='utf-8')
            values = {key: format(index, '096x')
                      for index, key in enumerate(local.LEGACY_CREDENTIAL_KEYS, 1)}
            env.write_text('\n'.join(f'{key}={value}' for key, value in values.items()),
                           encoding='utf-8')
            expected = {current: values[old] for old, current in local.LEGACY_CREDENTIAL_KEYS.items()}
            with patch.object(local, 'ENV', env):
                self.assertEqual(local.config(create=True), expected)
                self.assertEqual(local.config(create=False), expected)
            self.assertTrue(env.read_text(encoding='utf-8').startswith('# Local credentials\n'))


class PortCheckTest(unittest.TestCase):
    def test_free_port_is_released(self):
        with socket.socket() as sock:
            sock.bind(('127.0.0.1', 0))
            port = sock.getsockname()[1]
        check_port(port)
        check_port(port)

    def test_live_listener_is_rejected(self):
        with socket.socket() as listener:
            if os.name == 'posix':
                listener.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            listener.bind(('127.0.0.1', 0))
            listener.listen()
            with self.assertRaises(OSError) as error:
                check_port(listener.getsockname()[1])
            self.assertIn(error.exception.errno, (errno.EADDRINUSE, errno.EACCES))

    @unittest.skipUnless(os.name == 'posix', 'POSIX address reuse only')
    def test_restart_after_server_active_close(self):
        with socket.socket() as server:
            server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            server.bind(('127.0.0.1', 0))
            server.listen()
            address = server.getsockname()
            with socket.create_connection(address, timeout=5) as client:
                connection, _ = server.accept()
                connection.close()  # Server closes first, leaving its port in TIME_WAIT.
                self.assertEqual(client.recv(1), b'')
        check_port(address[1])


if __name__ == '__main__':
    unittest.main()
