import { createAuthClient } from './authClient';

const session = (token = 'fixture-access') => ({
  userId: 'user-A',
  sessionId: 'session-A',
  accessToken: token,
  expiresAt: '2099-01-01T00:00:00Z',
});
const response = (data, status = 200) => ({
  ok: status >= 200 && status < 300,
  status,
  headers: { get: () => null },
  json: async () => data,
});
const deferred = () => {
  let resolve;
  const promise = new Promise((done) => {
    resolve = done;
  });
  return { promise, resolve };
};

test('many concurrent 401 responses share one refresh and retry with the new token', async () => {
  const gate = deferred();
  const send = jest.fn(async (url, options) => {
    if (url.endsWith('/refresh')) {
      await gate.promise;
      return response(session('new-access'));
    }
    if (url.endsWith('/auth/sessions')) return response(session(), 201);
    return options.headers.Authorization === 'Bearer new-access' ? response({}) : response({}, 401);
  });
  const client = createAuthClient(send);
  await client.authenticate('a@example.invalid', 'fixture');
  const requests = Array.from({ length: 6 }, () => client.request('/api/v1/private'));
  await Promise.resolve();
  await Promise.resolve();
  await Promise.resolve();
  gate.resolve();
  await Promise.all(requests);
  expect(send.mock.calls.filter(([url]) => url.endsWith('/refresh'))).toHaveLength(1);
  expect(
    send.mock.calls.filter(([, options]) => options.headers.Authorization === 'Bearer new-access'),
  ).toHaveLength(6);
});

test('revoked refresh ends the session without a retry loop', async () => {
  const send = jest.fn(async (url) =>
    response(
      url.endsWith('/auth/sessions') ? session() : {},
      url.endsWith('/auth/sessions') ? 201 : 401,
    ),
  );
  const client = createAuthClient(send);
  await client.authenticate('a@example.invalid', 'fixture');
  await expect(client.request('/api/v1/private')).rejects.toMatchObject({ status: 401 });
  await expect(client.request('/api/v1/private')).rejects.toMatchObject({
    code: 'SESSION_EXPIRED',
  });
  expect(client.getSnapshot().session).toBeNull();
  expect(send).toHaveBeenCalledTimes(3);
});

test('a second protected 401 after successful refresh ends the session', async () => {
  const send = jest.fn(async (url) =>
    url.endsWith('/auth/sessions') || url.endsWith('/refresh')
      ? response(session())
      : response({}, 401),
  );
  const client = createAuthClient(send);
  await client.authenticate('a@example.invalid', 'fixture');
  await expect(client.request('/api/v1/private')).rejects.toMatchObject({ status: 401 });
  expect(send).toHaveBeenCalledTimes(4);
  expect(client.getSnapshot().session).toBeNull();
});

test('403 is an authorization error and does not refresh or clear a valid session', async () => {
  const send = jest.fn(async (url) =>
    url.endsWith('/auth/sessions') ? response(session()) : response({}, 403),
  );
  const client = createAuthClient(send);
  await client.authenticate('a@example.invalid', 'fixture');
  await expect(client.request('/api/v1/private')).rejects.toMatchObject({ status: 403 });
  expect(send).toHaveBeenCalledTimes(2);
  expect(client.getSnapshot().session.userId).toBe('user-A');
});

test('a late refresh cannot restore a cleared session', async () => {
  const gate = deferred();
  const client = createAuthClient(() => gate.promise);
  const pending = client.refresh();
  client.clear('Đã đăng xuất.');
  gate.resolve(response(session()));
  await expect(pending).rejects.toMatchObject({ name: 'AbortError' });
  expect(client.getSnapshot().session).toBeNull();
});

test('a late response from a previous account is discarded', async () => {
  const gate = deferred();
  const client = createAuthClient(async (url) =>
    url.endsWith('/auth/sessions') ? response(session()) : gate.promise,
  );
  await client.authenticate('a@example.invalid', 'fixture');
  const pending = client.request('/api/v1/private');
  client.clear();
  gate.resolve(response({ private: 'old-user' }));
  await expect(pending).rejects.toMatchObject({ name: 'AbortError' });
});

test('login waits for an older refresh to finish setting its cookie', async () => {
  const gate = deferred();
  const send = jest.fn(async (url) =>
    url.endsWith('/refresh') ? gate.promise : response(session('login-token'), 201),
  );
  const client = createAuthClient(send);
  const refreshing = client.refresh().catch(() => null);
  const login = client.authenticate('a@example.invalid', 'fixture');
  expect(send).toHaveBeenCalledTimes(1);
  gate.resolve(response(session('old-refresh')));
  await refreshing;
  await login;
  expect(client.getSnapshot().session.accessToken).toBe('login-token');
});

test('initialization is shared across StrictMode mounts', async () => {
  const send = jest.fn(async () => response({}, 401));
  const client = createAuthClient(send);
  await Promise.all([client.initialize(), client.initialize()]);
  expect(send).toHaveBeenCalledTimes(1);
  expect(client.getSnapshot().ready).toBe(true);
});

test('malformed sessions are rejected, sensitive response fields are not accepted', async () => {
  const client = createAuthClient(async () =>
    response({ ...session(), refreshToken: 'must-not-be-returned' }),
  );
  await expect(client.authenticate('a@example.invalid', 'fixture')).rejects.toMatchObject({
    code: 'INVALID_RESPONSE',
  });
  expect(client.getSnapshot().session).toBeNull();
});

test('account methods load all pages before deciding whether the last method can be removed', async () => {
  const send = jest.fn(async (url) => {
    if (url.endsWith('/auth/sessions')) return response(session());
    return response({
      items: [
        {
          methodId: url.includes('?') ? 'method-B' : 'method-A',
          provider: 'GOOGLE',
          linkedAt: '2026-12-01T00:00:00Z',
        },
      ],
      nextCursor: url.includes('?') ? null : 'next-method',
    });
  });
  const client = createAuthClient(send);
  await client.authenticate('a@example.invalid', 'fixture');
  expect(await client.methods()).toHaveLength(2);
  expect(send.mock.calls[2][0]).toBe('/api/v1/auth/methods?cursor=next-method');
});

test('a repeated pagination cursor fails instead of looping', async () => {
  const client = createAuthClient(async (url) =>
    response(url.endsWith('/auth/sessions') ? session() : { items: [], nextCursor: 'same' }),
  );
  await client.authenticate('a@example.invalid', 'fixture');
  await expect(client.methods()).rejects.toMatchObject({ code: 'INVALID_RESPONSE' });
});

test('server errors are translated without reflecting arbitrary server details', async () => {
  const client = createAuthClient(async () =>
    response({ code: 'INVALID_PROOF', detail: 'sensitive-server-detail' }, 422),
  );
  await expect(client.submit('/email-verifications', { proof: 'fixture-proof' })).rejects.toThrow(
    'Mã xác minh không hợp lệ',
  );
  await expect(
    client.submit('/email-verifications', { proof: 'fixture-proof' }),
  ).rejects.not.toThrow('sensitive-server-detail');
});

test('password changes and method removal clear private session state only after success', async () => {
  const client = createAuthClient(async (url) =>
    url.endsWith('/auth/sessions') ? response(session()) : response(null, 204),
  );
  await client.authenticate('a@example.invalid', 'fixture');
  await client.changePassword({ currentPassword: 'fixture-old', newPassword: 'fixture-new' });
  expect(client.getSnapshot().session).toBeNull();
  await client.authenticate('a@example.invalid', 'fixture');
  await client.unlink('method-A');
  expect(client.getSnapshot().session).toBeNull();
});

test('tokens stay out of storage and URLs, cookies and no-store are sent', async () => {
  const stored = jest.spyOn(Storage.prototype, 'setItem');
  const send = jest.fn(async () => response(session()));
  const client = createAuthClient(send);
  await client.authenticate('a@example.invalid', 'fixture-password');
  await client.request('/api/v1/private');
  expect(stored).not.toHaveBeenCalled();
  expect(send.mock.calls[1][0]).toBe('/api/v1/private');
  expect(send.mock.calls[1][1]).toMatchObject({
    credentials: 'same-origin',
    cache: 'no-store',
    headers: { Authorization: 'Bearer fixture-access' },
  });
  stored.mockRestore();
});

test('link redirects accept only the chosen provider authorization origin', async () => {
  const client = createAuthClient(async (url) =>
    response(
      url.endsWith('/auth/sessions')
        ? session()
        : { authorizationUrl: 'https://attacker.invalid/capture' },
    ),
  );
  await client.authenticate('a@example.invalid', 'fixture');
  await expect(client.startLink('github')).rejects.toMatchObject({ code: 'INVALID_RESPONSE' });
});

test('existing HTTP consumers keep their serialized request body unchanged', async () => {
  const send = jest.fn(async () => response(session()));
  const client = createAuthClient(send);
  await client.authenticate('a@example.invalid', 'fixture');
  const body = JSON.stringify({ title: 'Lớp mẫu' });
  await client.request('/api/v1/classes', { method: 'POST', body });
  expect(send.mock.calls[1][1].body).toBe(body);
});

test('logout during reauthentication waits and revokes the new current session', async () => {
  const gate = deferred();
  let logins = 0;
  const send = jest.fn(async (url) => {
    if (url.endsWith('/auth/sessions')) {
      if (++logins === 1) return response(session());
      await gate.promise;
      return response({ ...session('new-login'), sessionId: 'session-new' });
    }
    return response(null, 204);
  });
  const client = createAuthClient(send);
  await client.authenticate('a@example.invalid', 'fixture');
  const reauth = client.authenticate('a@example.invalid', 'fixture', { reauthenticate: true });
  const logout = client.logout();
  gate.resolve();
  await reauth;
  await logout;
  expect(send.mock.calls[2][0]).toBe('/api/v1/auth/sessions/session-new');
  expect(client.getSnapshot().session).toBeNull();
});
