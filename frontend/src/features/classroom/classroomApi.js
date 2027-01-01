const apiRoot = '/api/v1';
const datePattern = /^\d{4}-\d{2}-\d{2}T/;
const id = (value) => typeof value === 'string' && /^[A-Za-z0-9_-]+$/.test(value);
const date = (value) => typeof value === 'string' && datePattern.test(value);
const text = (value) => typeof value === 'string';
const oneOf = (value, options) => options.includes(value);
const all = (value, check) => Array.isArray(value) && value.every(check);

const classroom = (item) =>
  item && id(item.classId) && text(item.title) && oneOf(item.state, ['ACTIVE', 'ARCHIVED']);
const group = (item) => item && id(item.groupId) && text(item.name);
const member = (item) =>
  item &&
  id(item.membershipId) &&
  id(item.userId) &&
  id(item.classId) &&
  Number.isInteger(item.revision) &&
  oneOf(item.role, ['STUDENT', 'TEACHING_ASSISTANT']) &&
  oneOf(item.state, ['ACTIVE', 'REMOVED', 'LEFT']) &&
  all(item.groupIds, id);
const invite = (item) =>
  item &&
  id(item.invitationId) &&
  date(item.expiresAt) &&
  oneOf(item.state, ['ACTIVE', 'EXPIRED', 'REVOKED', 'CLASS_ARCHIVED']);

const page = (check) => (body) =>
  body && all(body.items, check) && (body.nextCursor === null || text(body.nextCursor));

const messages = {
  400: 'Yêu cầu chưa hợp lệ. Kiểm tra thông tin rồi thử lại.',
  401: 'Phiên đăng nhập đã hết hạn hoặc thông tin đăng nhập chưa đúng.',
  403: 'Tài khoản không có quyền thực hiện thao tác này.',
  404: 'Không tìm thấy dữ liệu hoặc quyền truy cập đã thay đổi.',
  409: 'Trạng thái lớp hoặc thành viên đã thay đổi. Tải lại để tiếp tục.',
  412: 'Dữ liệu đã được cập nhật. Tải lại trước khi lưu.',
  422: 'Kiểm tra thông tin đã nhập và các nhóm đã chọn.',
  429: 'Có quá nhiều yêu cầu. Thử lại sau.',
  503: 'Dịch vụ đang gián đoạn. Thử lại sau.',
};

class ClassroomRequestError extends Error {
  constructor(status, code) {
    super(
      code === 'MEMBERSHIP_EXISTS'
        ? 'Tài khoản này đã có bản ghi trong lớp. Hãy kiểm tra danh sách thành viên.'
        : messages[status] || 'Không thể hoàn tất thao tác. Hãy thử lại.',
    );
    this.status = status;
  }
}

async function request(path, { token, method = 'GET', body, key, etag, signal, validate } = {}) {
  const headers = { Accept: 'application/json' };
  if (typeof token === 'string') headers.Authorization = `Bearer ${token}`;
  if (body) headers['Content-Type'] = 'application/json';
  if (key) headers['Idempotency-Key'] = key;
  if (etag) headers['If-Match'] = etag;
  const send = typeof token === 'function' ? token : fetch;
  const response = await send(`${apiRoot}${path}`, {
    method,
    headers,
    body: body ? JSON.stringify(body) : undefined,
    credentials: 'same-origin',
    cache: 'no-store',
    signal,
  });
  if (!response.ok) {
    const problem = await response.json().catch(() => null);
    throw new ClassroomRequestError(response.status, problem?.code);
  }
  const data = response.status === 204 ? null : await response.json();
  if (validate && !validate(data)) throw new Error('Dữ liệu trả về chưa đúng định dạng.');
  return {
    data,
    etag: response.headers.get('ETag'),
    mayManage: response.headers.get('X-Classroom-Manage') === 'true',
    mayCreate: response.headers.get('X-Classroom-Create') === 'true',
  };
}

export async function signIn(email, password, signal) {
  const { data } = await request('/auth/sessions', {
    method: 'POST',
    body: { email, password },
    validate: (body) => body && id(body.sessionId) && id(body.userId) && text(body.accessToken),
    signal,
  });
  return data;
}

export function signOut(session) {
  return request(`/auth/sessions/${session.sessionId}`, {
    method: 'DELETE',
    token: session.accessToken,
  });
}

export function listClasses(token, cursor, signal) {
  const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : '';
  return request(`/classes${query}`, { token, signal, validate: page(classroom) });
}

export async function loadClass(token, classId, signal) {
  const path = `/classes/${encodeURIComponent(classId)}`;
  const selected = await request(path, { token, signal, validate: classroom });
  if (!selected.mayManage)
    return { ...selected, groups: [], invites: [], members: [], cursor: null };
  const [groups, invites, members] = await Promise.all([
    request(`${path}/groups`, { token, signal, validate: (items) => all(items, group) }),
    request(`${path}/invitations`, { token, signal, validate: (items) => all(items, invite) }),
    listMembers(token, classId, null, signal),
  ]);
  return {
    ...selected,
    groups: groups.data,
    invites: invites.data,
    members: members.data.items,
    cursor: members.data.nextCursor,
  };
}

export function listMembers(token, classId, cursor, signal) {
  const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : '';
  return request(`/classes/${encodeURIComponent(classId)}/memberships${query}`, {
    token,
    signal,
    validate: page(member),
  });
}

export function createActions(token) {
  const keys = new Map();
  return async (path, { method = 'POST', body, etag } = {}) => {
    const fingerprint = JSON.stringify([path, method, body, etag]);
    if (method === 'POST' && !keys.has(fingerprint))
      keys.set(fingerprint, window.crypto.randomUUID());
    const validate =
      method === 'DELETE'
        ? undefined
        : path === '/classes' || path.endsWith('/archivals')
          ? classroom
          : path.endsWith('/invitations')
            ? (item) => item && id(item.invitationId) && date(item.expiresAt) && text(item.code)
            : path.endsWith('/groups')
              ? group
              : member;
    const result = await request(path, {
      token,
      method,
      body,
      etag,
      validate,
      key: keys.get(fingerprint),
    });
    keys.delete(fingerprint);
    return result.data;
  };
}
