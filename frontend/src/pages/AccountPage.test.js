import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { AuthProvider } from '../features/auth';
import { createAuthClient } from '../features/auth/api/authClient';
import AccountPage from './AccountPage';

jest.mock('react-router-dom', () => {
  const { TextDecoder, TextEncoder } = jest.requireActual('util');
  Object.assign(global, { TextDecoder, TextEncoder });
  return jest.requireActual('react-router');
});

const session = {
  userId: 'user-A',
  sessionId: 'session-A',
  accessToken: 'fixture-access',
  expiresAt: '2099-01-01T00:00:00Z',
};
const method = { methodId: 'method-A', provider: 'EMAIL', linkedAt: '2026-12-01T00:00:00Z' };
const response = (data, status = 200) => ({
  ok: status >= 200 && status < 300,
  status,
  headers: { get: () => null },
  json: async () => data,
});

async function mount(path = '/auth', handler) {
  const send = jest.fn(async (url, options) => {
    if (url.endsWith('/refresh')) return response({}, 401);
    if (handler) {
      const result = await handler(url, options);
      if (result) return result;
    }
    if (url.endsWith('/auth/sessions') && options.method === 'POST') return response(session, 201);
    if (url.endsWith('/methods')) return response({ items: [method], nextCursor: null });
    if (url.endsWith('/auth/sessions'))
      return response({
        items: [
          {
            sessionId: session.sessionId,
            current: true,
            issuedAt: '2026-12-01T00:00:00Z',
            expiresAt: session.expiresAt,
          },
        ],
        nextCursor: null,
      });
    return response(null, 204);
  });
  const client = createAuthClient(send);
  render(
    <AuthProvider client={client}>
      <MemoryRouter initialEntries={[path]}>
        <AccountPage />
      </MemoryRouter>
    </AuthProvider>,
  );
  await screen.findByLabelText(
    path.includes('verify') || path.includes('reset') ? 'Mã xác minh' : 'Email',
  );
  return { client, send };
}

async function login() {
  fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'a@example.invalid' } });
  fireEvent.change(screen.getByLabelText('Mật khẩu'), { target: { value: 'fixture-password' } });
  fireEvent.click(screen.getByRole('button', { name: 'Đăng nhập' }));
  await screen.findByRole('heading', { name: 'Phương thức đăng nhập' });
  await screen.findByText('Email và mật khẩu');
}

test('register validates confirmation and submits only the API fields, then verifies in the same browser', async () => {
  const { send } = await mount('/auth?view=register', (url) =>
    url.endsWith('/registrations') ? response({ status: 'ACCEPTED' }, 202) : null,
  );
  fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'a@example.invalid' } });
  fireEvent.change(screen.getByLabelText('Mật khẩu'), { target: { value: 'fixture-password' } });
  fireEvent.change(screen.getByLabelText('Nhập lại mật khẩu'), { target: { value: 'different' } });
  fireEvent.click(screen.getByRole('button', { name: 'Đăng ký' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('Hai mật khẩu chưa khớp.');
  expect(screen.getByLabelText('Nhập lại mật khẩu')).toHaveFocus();
  expect(send).toHaveBeenCalledTimes(1);
  fireEvent.change(screen.getByLabelText('Nhập lại mật khẩu'), {
    target: { value: 'fixture-password' },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Đăng ký' }));
  await screen.findByText(/Đã nhận yêu cầu/);
  const call = send.mock.calls.find(([url]) => url.endsWith('/registrations'));
  expect(JSON.parse(call[1].body)).toEqual({
    email: 'a@example.invalid',
    password: 'fixture-password',
  });
  expect(call[1].credentials).toBe('same-origin');
  fireEvent.click(screen.getByRole('link', { name: 'Đã có mã xác minh' }));
  fireEvent.change(await screen.findByLabelText('Mã xác minh'), {
    target: { value: 'fixture-proof' },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Xác minh email' }));
  await screen.findByText('Đã xác minh email. Bạn có thể đăng nhập.');
});

test('wrong credentials or a locked account leave the form usable and focus its first field', async () => {
  await mount('/auth', () => response({ code: 'UNAUTHENTICATED', detail: 'private' }, 401));
  fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'locked@example.invalid' } });
  fireEvent.change(screen.getByLabelText('Mật khẩu'), { target: { value: 'fixture' } });
  fireEvent.click(screen.getByRole('button', { name: 'Đăng nhập' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(
    'tài khoản chưa xác minh hoặc đã bị khóa',
  );
  expect(screen.getByLabelText('Email')).toHaveFocus();
  expect(screen.queryByText('private')).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Đăng nhập' })).toBeEnabled();
});

test('invalid reset proof is explained without putting the code in navigation', async () => {
  const { send } = await mount('/auth?view=reset', () => response({ code: 'INVALID_PROOF' }, 422));
  fireEvent.change(screen.getByLabelText('Mã xác minh'), { target: { value: 'fixture-bad-code' } });
  fireEvent.change(screen.getByLabelText('Mật khẩu mới'), { target: { value: 'fixture-new' } });
  fireEvent.change(screen.getByLabelText('Nhập lại mật khẩu'), {
    target: { value: 'fixture-new' },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Đặt lại mật khẩu' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('Mã xác minh không hợp lệ');
  expect(send.mock.calls[1][0]).toBe('/api/v1/auth/password-reset-confirmations');
  expect(screen.getByRole('link', { name: 'Yêu cầu mã mới' })).toHaveAttribute(
    'href',
    '/auth?view=forgot',
  );
});

test('login displays methods and sessions, prevents removal of the last method', async () => {
  await mount();
  await login();
  expect(screen.getByRole('button', { name: 'Gỡ Email và mật khẩu' })).toBeDisabled();
  expect(screen.getByText('Phiên hiện tại')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Liên kết Google' })).toBeEnabled();
});

test('revoking the current session confirms first and removes private UI', async () => {
  const { client, send } = await mount();
  await login();
  fireEvent.click(screen.getByRole('button', { name: 'Thu hồi phiên hiện tại' }));
  const dialog = await screen.findByRole('dialog');
  expect(send.mock.calls.some(([, options]) => options.method === 'DELETE')).toBe(false);
  fireEvent.click(within(dialog).getByRole('button', { name: 'Xác nhận' }));
  await screen.findByRole('button', { name: 'Đăng nhập' });
  expect(client.getSnapshot().session).toBeNull();
  expect(screen.queryByText('Email và mật khẩu')).not.toBeInTheDocument();
});

test('clearing or changing session removes private data and ignores delayed list responses', async () => {
  let release;
  const pending = new Promise((resolve) => {
    release = resolve;
  });
  const { client } = await mount('/auth', (url) => (url.endsWith('/methods') ? pending : null));
  fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'a@example.invalid' } });
  fireEvent.change(screen.getByLabelText('Mật khẩu'), { target: { value: 'fixture' } });
  fireEvent.click(screen.getByRole('button', { name: 'Đăng nhập' }));
  await screen.findByRole('heading', { name: 'Phương thức đăng nhập' });
  act(() => client.clear('Phiên đã hết hạn.'));
  await act(async () => release(response({ items: [method], nextCursor: null })));
  expect(screen.queryByText('Email và mật khẩu')).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Đăng nhập' })).toBeInTheDocument();
});

test('a failed settings load shows retry and recovers', async () => {
  let fail = true;
  await mount('/auth', (url) => (url.endsWith('/methods') && fail ? response({}, 503) : null));
  fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'a@example.invalid' } });
  fireEvent.change(screen.getByLabelText('Mật khẩu'), { target: { value: 'fixture' } });
  fireEvent.click(screen.getByRole('button', { name: 'Đăng nhập' }));
  await screen.findByRole('button', { name: 'Tải lại' });
  fail = false;
  fireEvent.click(screen.getByRole('button', { name: 'Tải lại' }));
  await screen.findByText('Email và mật khẩu');
});

test('provider popup can be canceled without starting a new session', async () => {
  const popup = { opener: {}, closed: false, close: jest.fn(), location: { replace: jest.fn() } };
  jest.spyOn(window, 'open').mockReturnValue(popup);
  const { client } = await mount();
  fireEvent.click(screen.getByRole('button', { name: 'GitHub' }));
  await waitFor(() =>
    expect(popup.location.replace).toHaveBeenCalledWith('/api/v1/auth/oauth/github/authorize'),
  );
  fireEvent.click(screen.getByRole('button', { name: 'Hủy đăng nhập' }));
  expect(popup.close).toHaveBeenCalled();
  expect(client.getSnapshot().session).toBeNull();
  expect(screen.getByText(/Đã hủy trên trình duyệt/)).toBeInTheDocument();
  window.open.mockRestore();
});
