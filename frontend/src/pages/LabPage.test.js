import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { useAuth } from '../features/auth';
import { createLabApi } from '../features/labs/labApi';
import LabPage from './LabPage';

jest.mock('react-router-dom', () => {
  const { TextDecoder, TextEncoder } = jest.requireActual('util');
  Object.assign(global, { TextDecoder, TextEncoder });
  return jest.requireActual('react-router');
});
jest.mock('../features/auth', () => ({ useAuth: jest.fn() }));
jest.mock('../features/labs/labApi', () => ({ createLabApi: jest.fn() }));

const emptyPage = { data: { items: [], nextCursor: null } };
let client;
let api;
function app() {
  return (
    <MemoryRouter initialEntries={['/classes/class-a/labs']}>
      <Routes>
        <Route path="/classes/:classId/labs" element={<LabPage />} />
      </Routes>
    </MemoryRouter>
  );
}
function classroom(manage = true) {
  return {
    headers: { get: () => String(manage) },
    json: async () => ({ title: 'Lớp dữ liệu giả' }),
  };
}
beforeEach(() => {
  client = { request: jest.fn(async () => classroom()) };
  api = {
    labs: jest.fn(async () => emptyPage),
    drafts: jest.fn(async () => emptyPage),
    members: jest.fn(async () => emptyPage),
  };
  createLabApi.mockReturnValue(api);
  useAuth.mockReturnValue({ session: { sessionId: 'session-a' }, ready: true, client });
});

test('tải, lỗi rồi thử lại tải đúng dữ liệu và có trạng thái rỗng', async () => {
  client.request.mockRejectedValueOnce(new Error('Mất kết nối lớp.'));
  render(app());
  expect(await screen.findByRole('alert')).toHaveTextContent('Mất kết nối lớp.');
  fireEvent.click(screen.getByRole('button', { name: 'Tải lại dữ liệu' }));
  await screen.findByText('Chưa có Lab trong phạm vi của bạn.');
  expect(screen.getByRole('button', { name: 'Soạn Lab mới' })).toBeEnabled();
  expect(client.request).toHaveBeenCalledTimes(2);
});

test('sinh viên không tải nháp, thành viên quản lý hoặc hiện nút giao', async () => {
  client.request.mockResolvedValue(classroom(false));
  render(app());
  await screen.findByText('Chưa có Lab trong phạm vi của bạn.');
  expect(api.drafts).not.toHaveBeenCalled();
  expect(api.members).not.toHaveBeenCalled();
  expect(screen.queryByRole('button', { name: 'Soạn Lab mới' })).not.toBeInTheDocument();
});

test('về danh sách sau khi lưu nháp tải lại bản vừa lưu', async () => {
  let draft;
  api.drafts.mockImplementation(async () => ({
    data: { items: draft ? [draft] : [], nextCursor: null },
  }));
  api.save = jest.fn(async (_, input) => {
    draft = { draftId: 'draft-a', revision: 1, input };
    return { data: draft, etag: '"1"' };
  });
  render(app());
  fireEvent.click(await screen.findByRole('button', { name: 'Soạn Lab mới' }));
  fireEvent.change(screen.getByLabelText('Tên Lab'), { target: { value: 'Nháp vừa lưu' } });
  fireEvent.click(screen.getByRole('button', { name: 'Lưu nháp' }));
  await screen.findByText('Đã lưu nháp trên máy chủ.');
  fireEvent.click(screen.getByRole('button', { name: 'Về danh sách Lab' }));
  expect(await screen.findByRole('button', { name: 'Tiếp tục soạn: Nháp vừa lưu' })).toBeEnabled();
});

test('đổi phiên xóa nháp đang soạn và bỏ phản hồi cũ đến muộn', async () => {
  let finishOld;
  api.labs.mockImplementationOnce(
    () =>
      new Promise((resolve) => {
        finishOld = resolve;
      }),
  );
  const view = render(app());
  await waitFor(() => expect(api.labs).toHaveBeenCalledTimes(1));
  expect(screen.getByRole('status')).toHaveTextContent('Đang tải Lab');
  useAuth.mockReturnValue({ session: { sessionId: 'session-b' }, ready: true, client });
  view.rerender(app());
  await screen.findByRole('button', { name: 'Soạn Lab mới' });
  fireEvent.click(screen.getByRole('button', { name: 'Soạn Lab mới' }));
  fireEvent.change(screen.getByLabelText('Tên Lab'), { target: { value: 'Nháp phiên B' } });
  await act(async () => {
    finishOld(emptyPage);
  });
  expect(screen.getByLabelText('Tên Lab')).toHaveValue('Nháp phiên B');
  useAuth.mockReturnValue({ session: { sessionId: 'session-c' }, ready: true, client });
  view.rerender(app());
  await screen.findByRole('button', { name: 'Soạn Lab mới' });
  expect(screen.queryByLabelText('Tên Lab')).not.toBeInTheDocument();
});
