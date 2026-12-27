"""Regression tests for the CC-56 startup port check. No JVM or Docker needed."""
import errno
import os
import socket
import unittest

from local import check_port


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
