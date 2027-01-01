import { act, renderHook } from '@testing-library/react';
import useProviderFlow from './useProviderFlow';

let popup;
beforeEach(() => {
  jest.useFakeTimers();
  popup = {
    opener: {},
    closed: false,
    close: jest.fn(),
    location: {
      replace: jest.fn(),
      origin: window.location.origin,
      pathname: '/api/v1/auth/oauth/github/callback',
    },
    document: { readyState: 'complete', body: { textContent: '{"code":"INVALID_REQUEST"}' } },
  };
  jest.spyOn(window, 'open').mockReturnValue(popup);
});
afterEach(() => {
  jest.restoreAllMocks();
  jest.useRealTimers();
});

test('provider refusal returns a safe error and does not refresh a session', async () => {
  const client = { refresh: jest.fn() };
  const { result } = renderHook(() => useProviderFlow(client));
  await act(async () => result.current.start('github'));
  await act(async () => jest.advanceTimersByTime(500));
  expect(result.current.error).toContain('Nhà cung cấp đã từ chối');
  expect(result.current.pending).toBe(false);
  expect(client.refresh).not.toHaveBeenCalled();
  expect(popup.close).toHaveBeenCalled();
});

test('a linked identity conflict explains how to use the existing account', async () => {
  popup.document.body.textContent = '{"code":"IDENTITY_CONFLICT","detail":"private"}';
  const { result } = renderHook(() => useProviderFlow({}));
  await act(async () => result.current.start('google'));
  await act(async () => jest.advanceTimersByTime(500));
  expect(result.current.error).toContain('đăng nhập bằng phương thức hiện có');
  expect(result.current.error).not.toContain('private');
});

test('successful provider sign-in restores the session via the HttpOnly cookie', async () => {
  popup.location.pathname = '/';
  const client = { refresh: jest.fn(async () => {}) };
  const { result } = renderHook(() => useProviderFlow(client));
  await act(async () => result.current.start('github'));
  await act(async () => jest.advanceTimersByTime(500));
  expect(client.refresh).toHaveBeenCalledTimes(1);
  expect(result.current.notice).toBe('Đã đăng nhập.');
});

test('unmount cancels polling and closes the provider window', async () => {
  popup.location.pathname = '/';
  const client = { refresh: jest.fn() };
  const { result, unmount } = renderHook(() => useProviderFlow(client));
  await act(async () => result.current.start('github'));
  unmount();
  expect(popup.close).toHaveBeenCalled();
  await act(async () => jest.advanceTimersByTime(1000));
  expect(client.refresh).not.toHaveBeenCalled();
});
