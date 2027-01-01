import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import ClassroomPage from './ClassroomPage';
import { AuthProvider } from '../features/auth';
import { createAuthClient } from '../features/auth/api/authClient';

jest.mock('react-router-dom', () => {
  const { TextDecoder, TextEncoder } = jest.requireActual('util');
  Object.assign(global, { TextDecoder, TextEncoder });
  return jest.requireActual('react-router');
});
const classId = 'bf4b68a7-511e-4b31-8a4a-37d80ab4c8af';
const memberId = '014efe67-7fab-48ac-bd45-ecc51eb4a2e3';
const groupId = '2bbdd19e-219b-4a57-a8eb-cdd4c5b94924';
const userId = '84206b44-7df9-4121-9d32-6850f6532ef6';
const classInfo = { classId, title: 'Lập trình Java', state: 'ACTIVE' };
const memberInfo = {
  membershipId: memberId,
  classId,
  userId,
  role: 'TEACHING_ASSISTANT',
  state: 'ACTIVE',
  revision: 1,
  groupIds: [groupId],
};

function response(data, status = 200, headers = {}) {
  return {
    ok: status >= 200 && status < 300,
    status,
    headers: { get: (key) => headers[key] ?? null },
    json: async () => data,
  };
}

async function enter(path = '/classes') {
  const client = createAuthClient();
  await client.authenticate('gv@example.invalid', 'fixture-password');
  client.initialize = () => Promise.resolve();
  render(
    <AuthProvider client={client}>
      <MemoryRouter initialEntries={[path]}>
        <ClassroomPage />
      </MemoryRouter>
    </AuthProvider>,
  );
  await screen.findByRole('heading', { name: 'Lớp của tôi' });
}

beforeEach(() => {
  global.fetch = jest.fn();
  let sequence = 0;
  Object.defineProperty(window, 'crypto', {
    configurable: true,
    value: { randomUUID: () => `classroom-request-key-${++sequence}` },
  });
});

afterEach(() => {
  delete global.fetch;
});

test('AC1 tạo lớp, phát và thu hồi mã rồi lưu trữ có xác nhận', async () => {
  let created = false;
  let issued = false;
  let revoked = false;
  let archived = false;
  const expiresAt = '2099-09-01T08:00:00Z';
  const path = `/api/v1/classes/${classId}`;
  fetch.mockImplementation(async (url, options) => {
    const method = options.method;
    if (url.endsWith('/auth/sessions')) {
      return response(
        { sessionId: 'session', userId, accessToken: 'fixture', expiresAt: '2099-01-01T00:00:00Z' },
        201,
      );
    }
    if (url === '/api/v1/classes' && method === 'POST') {
      created = true;
      return response(classInfo, 201);
    }
    if (url === '/api/v1/classes') {
      return response({ items: created ? [classInfo] : [], nextCursor: null }, 200, {
        'X-Classroom-Create': 'true',
      });
    }
    if (url === `${path}/invitations` && method === 'POST') {
      issued = true;
      return response({ invitationId: 'invite', code: 'fixture-code', expiresAt }, 201);
    }
    if (url === `${path}/invitations/invite` && method === 'DELETE') {
      revoked = true;
      return response(null, 204);
    }
    if (url === `${path}/archivals`) {
      archived = true;
      return response({ ...classInfo, state: 'ARCHIVED' }, 201);
    }
    if (url === path) {
      return response({ ...classInfo, state: archived ? 'ARCHIVED' : 'ACTIVE' }, 200, {
        ETag: '"1"',
        'X-Classroom-Manage': 'true',
      });
    }
    if (url.endsWith('/groups')) return response([]);
    if (url.endsWith('/memberships')) return response({ items: [], nextCursor: null });
    if (url.endsWith('/invitations')) {
      return response(
        issued
          ? [{ invitationId: 'invite', expiresAt, state: revoked ? 'REVOKED' : 'ACTIVE' }]
          : [],
      );
    }
    return response({}, 404);
  });

  await enter();
  await screen.findByText('Chưa có lớp nào.');
  fireEvent.change(screen.getByLabelText('Tên lớp'), { target: { value: classInfo.title } });
  fireEvent.click(screen.getByRole('button', { name: 'Tạo lớp' }));
  await screen.findByRole('heading', { name: classInfo.title });
  fireEvent.change(screen.getByLabelText('Hết hạn lúc'), { target: { value: '2099-09-01T15:00' } });
  fireEvent.click(screen.getByRole('button', { name: 'Phát mã mời' }));
  await screen.findByText('fixture-code');
  fireEvent.click(await screen.findByRole('button', { name: 'Thu hồi mã' }));
  let dialog = await screen.findByRole('dialog');
  fireEvent.click(within(dialog).getByRole('button', { name: 'Thu hồi mã' }));
  await screen.findByText('Đã thu hồi');
  expect(screen.queryByText('fixture-code')).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Lưu trữ lớp' }));
  dialog = await screen.findByRole('dialog');
  fireEvent.change(within(dialog).getByLabelText('Lý do'), { target: { value: 'Kết thúc kỳ' } });
  fireEvent.click(within(dialog).getByRole('button', { name: 'Lưu trữ lớp' }));
  await waitFor(() =>
    expect(screen.queryByRole('button', { name: 'Phát mã mời' })).not.toBeInTheDocument(),
  );
  expect(archived).toBe(true);
  const archiveRequest = fetch.mock.calls.find(([url]) => url === path + '/archivals');
  expect(archiveRequest[1].headers['If-Match']).toBe('"1"');
});

test('FR-13 phân công đích danh và thu hồi bằng phiên bản thành viên', async () => {
  let assigned = false;
  let removed = false;
  fetch.mockImplementation(async (url, options) => {
    if (url.endsWith('/auth/sessions')) {
      return response(
        { sessionId: 'session', userId, accessToken: 'fixture', expiresAt: '2099-01-01T00:00:00Z' },
        201,
      );
    }
    if (url === '/api/v1/classes') return response({ items: [classInfo], nextCursor: null });
    if (url.endsWith('/invitations')) return response([]);
    if (url.endsWith('/groups')) return response([{ groupId, name: 'Nhóm 1' }]);
    if (url.endsWith('/teaching-assistant-assignments')) {
      assigned = true;
      return response(memberInfo, 201);
    }
    if (url.endsWith(`/memberships/${memberId}`) && options.method === 'PUT') {
      removed = true;
      return response({ ...memberInfo, state: 'REMOVED', groupIds: [] });
    }
    if (url.endsWith('/memberships')) {
      return response({
        items: assigned ? [{ ...memberInfo, state: removed ? 'REMOVED' : 'ACTIVE' }] : [],
        nextCursor: null,
      });
    }
    return response(classInfo, 200, { ETag: '"1"', 'X-Classroom-Manage': 'true' });
  });

  await enter(`/classes?class=${classId}&view=members`);
  await screen.findByRole('heading', { name: 'Phân công trợ giảng' });
  fireEvent.change(screen.getByLabelText('Mã người dùng'), { target: { value: userId } });
  fireEvent.click(screen.getByRole('checkbox', { name: 'Nhóm 1' }));
  fireEvent.change(screen.getByLabelText('Lý do'), { target: { value: 'Phụ trách' } });
  fireEvent.click(screen.getByRole('button', { name: 'Phân công' }));
  fireEvent.click(await screen.findByRole('button', { name: 'Thu hồi quyền' }));
  const dialog = await screen.findByRole('dialog');
  fireEvent.change(within(dialog).getByLabelText('Lý do'), { target: { value: 'Hết phân công' } });
  fireEvent.click(within(dialog).getByRole('button', { name: 'Thu hồi quyền' }));
  await screen.findByText(/Đã thu hồi quyền ·/);
  const assignment = fetch.mock.calls.find(([url]) =>
    url.endsWith('/teaching-assistant-assignments'),
  );
  expect(JSON.parse(assignment[1].body)).toEqual({
    userId,
    groupIds: [groupId],
    reason: 'Phụ trách',
  });
  const removal = fetch.mock.calls.find(([, options]) => options.method === 'PUT');
  expect(removal[1].headers['If-Match']).toBe('"1"');
});

test('Không cho thao tác quản lý khi API trả quyền chỉ đọc', async () => {
  fetch.mockImplementation(async (url) => {
    if (url.endsWith('/auth/sessions')) {
      return response(
        { sessionId: 'session', userId, accessToken: 'fixture', expiresAt: '2099-01-01T00:00:00Z' },
        201,
      );
    }
    if (url === '/api/v1/classes') return response({ items: [classInfo], nextCursor: null });
    return response(classInfo, 200, { ETag: '"1"', 'X-Classroom-Manage': 'false' });
  });
  await enter(`/classes?class=${classId}`);
  await screen.findByText('Bạn không có quyền quản lý lớp này.');
  expect(screen.queryByRole('button', { name: 'Lưu trữ lớp' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Tạo lớp' })).not.toBeInTheDocument();
  expect(fetch.mock.calls.some(([url]) => url.endsWith('/invitations'))).toBe(false);
});
