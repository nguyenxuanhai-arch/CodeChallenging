const root = '/api/v1/auth';
const id = (value) => typeof value === 'string' && /^[A-Za-z0-9][A-Za-z0-9_-]{0,95}$/.test(value);
const date = (value) =>
  typeof value === 'string' &&
  /^\d{4}-\d{2}-\d{2}T/.test(value) &&
  Number.isFinite(Date.parse(value));
const record = (value, keys) =>
  value &&
  typeof value === 'object' &&
  !Array.isArray(value) &&
  Object.keys(value).every((key) => keys.includes(key));

export const sessionSchema = (value) =>
  record(value, ['userId', 'sessionId', 'accessToken', 'expiresAt']) &&
  id(value.userId) &&
  id(value.sessionId) &&
  typeof value.accessToken === 'string' &&
  value.accessToken.length > 0 &&
  value.accessToken.length <= 8192 &&
  date(value.expiresAt);
const methodSchema = (value) =>
  record(value, ['methodId', 'provider', 'linkedAt']) &&
  id(value.methodId) &&
  ['EMAIL', 'GOOGLE', 'GITHUB'].includes(value.provider) &&
  date(value.linkedAt);
const summarySchema = (value) =>
  record(value, ['sessionId', 'issuedAt', 'expiresAt', 'current']) &&
  id(value.sessionId) &&
  date(value.issuedAt) &&
  date(value.expiresAt) &&
  typeof value.current === 'boolean';
const pageSchema = (check) => (value) =>
  record(value, ['items', 'nextCursor']) &&
  Array.isArray(value.items) &&
  value.items.every(check) &&
  (value.nextCursor === null ||
    (typeof value.nextCursor === 'string' && value.nextCursor.length <= 2048));

const messages = {
  INVALID_LAB_CONFIGURATION:
    'Cấu hình Lab chưa hợp lệ. Kiểm tra trường được chỉ ra, tổng điểm và điểm nhóm.',
  STALE_VERSION:
    'Dữ liệu đã thay đổi. Lưu lại nội dung cần giữ rồi mở lại bản mới trước khi sửa tiếp.',
  LAB_CLOSED: 'Lab đã hết hạn. Chỉ gia hạn được khi Lab đang mở.',
  LAB_ALREADY_ASSIGNED: 'Nháp này đã được giao. Hãy tải lại danh sách Lab.',
  PROBLEM_VERSION_NOT_ASSIGNABLE:
    'Phiên bản đề này chưa sẵn sàng hoặc bạn chưa có quyền giao. Hãy chọn phiên bản khác.',

  UNAUTHENTICATED: 'Thông tin đăng nhập không đúng, tài khoản chưa xác minh hoặc đã bị khóa.',
  INVALID_PROOF: 'Mã xác minh không hợp lệ, đã dùng hoặc đã hết hạn. Hãy yêu cầu mã mới.',
  INVALID_PASSWORD: 'Mật khẩu hiện tại chưa đúng.',
  REAUTH_REQUIRED: 'Hãy xác minh lại tài khoản trước khi thay đổi phương thức đăng nhập.',
  LAST_LOGIN_METHOD:
    'Cần giữ ít nhất một phương thức đăng nhập. Hãy liên kết phương thức khác trước.',
  IDENTITY_CONFLICT:
    'Phương thức này đã thuộc một tài khoản. Hãy đăng nhập bằng phương thức hiện có rồi liên kết.',
  INVALID_RESPONSE: 'Dữ liệu dịch vụ trả về chưa đúng định dạng. Hãy thử lại.',
  SESSION_EXPIRED: 'Phiên đã hết hạn hoặc bị thu hồi. Hãy đăng nhập lại.',
  ACCOUNT_CHANGED:
    'Bạn đã đăng nhập sang tài khoản khác. Hãy kiểm tra tài khoản trước khi tiếp tục.',
  SESSION_CHANGED: 'Phiên đăng nhập đã thay đổi. Hãy kiểm tra tài khoản và thử đăng xuất lại.',
  PROVIDER_DENIED:
    'Nhà cung cấp đã từ chối hoặc không hoàn tất xác minh. Liên kết hiện có được giữ nguyên; bạn có thể thử lại.',
};

export class AuthError extends Error {
  constructor(status, code, retryAfter) {
    super(
      messages[code] ||
        (status === 429
          ? 'Có quá nhiều yêu cầu. Hãy chờ rồi thử lại.'
          : status >= 500
            ? 'Dịch vụ đang gián đoạn. Hãy thử lại sau.'
            : status === 403
              ? 'Bạn không có quyền thực hiện thao tác này.'
              : 'Không thể hoàn tất thao tác. Hãy kiểm tra thông tin rồi thử lại.'),
    );
    this.status = status;
    this.code = code;
    this.retryAfter = /^\d{1,6}$/.test(retryAfter || '') ? Number(retryAfter) : null;
  }
}

const stale = () => new DOMException('Yêu cầu đã kết thúc.', 'AbortError');

/** Keeps access tokens in memory; the browser owns the HttpOnly refresh cookie. */
export function createAuthClient(send = (...args) => fetch(...args)) {
  let snapshot = { session: null, ready: false, notice: '', error: '' };
  let generation = 0;
  let refreshing = null;
  let initialization = null;
  let authenticating = null;
  let ending = false;
  const listeners = new Set();
  const publish = (changes) => {
    snapshot = { ...snapshot, ...changes };
    listeners.forEach((listener) => listener());
  };
  const clear = (notice = '') => {
    generation += 1;
    publish({ session: null, ready: true, notice, error: '' });
  };

  async function raw(path, { token, body, headers, ...options } = {}) {
    const response = await send(path, {
      ...options,
      credentials: 'same-origin',
      cache: 'no-store',
      redirect: 'error',
      headers: {
        Accept: 'application/json',
        ...(body ? { 'Content-Type': 'application/json' } : {}),
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
        ...headers,
      },
      body: body ? (typeof body === 'string' ? body : JSON.stringify(body)) : undefined,
    });
    if (!response.ok) {
      const problem = await response.json().catch(() => null);
      const error = new AuthError(
        response.status,
        problem?.code,
        response.headers.get('Retry-After'),
      );
      error.fields = Array.isArray(problem?.errors)
        ? problem.errors
            .filter(
              (item) =>
                item &&
                typeof item.field === 'string' &&
                /^[A-Za-z0-9_.[\]]{1,96}$/.test(item.field),
            )
            .map((item) => item.field)
        : [];
      throw error;
    }
    return response;
  }

  async function json(response, validate) {
    const data = await response.json().catch(() => null);
    if (!validate(data)) throw new AuthError(502, 'INVALID_RESPONSE');
    return data;
  }

  function refresh() {
    if (refreshing?.generation === generation) return refreshing.promise;
    const started = generation;
    const run = async () => {
      if (started !== generation) throw stale();
      const next = await json(
        await raw(root + '/sessions/refresh', { method: 'POST' }),
        sessionSchema,
      );
      if (started !== generation) throw stale();
      if (snapshot.session && snapshot.session.userId !== next.userId) generation += 1;
      publish({ session: next, ready: true, error: '', notice: '' });
      return next;
    };
    const promise = (
      navigator.locks ? navigator.locks.request('auth-session-refresh', run) : run()
    ).catch((error) => {
      if (started === generation) {
        clear(error.status === 401 ? messages.SESSION_EXPIRED : '');
        if (error.status !== 401)
          publish({
            error:
              error instanceof TypeError
                ? 'Không kết nối được dịch vụ. Hãy thử lại.'
                : error.message,
          });
      }
      throw error;
    });
    refreshing = { generation: started, promise };
    promise
      .finally(() => {
        if (refreshing?.promise === promise) refreshing = null;
      })
      .catch(() => {});
    return promise;
  }

  // Session-derived routes must be resolved again if a refresh changes the session.
  async function request(path, options = {}) {
    const started = generation;
    let current = snapshot.session;
    if (!current) throw new AuthError(401, 'SESSION_EXPIRED');
    if (Date.parse(current.expiresAt) <= Date.now()) current = await refresh();
    if (started !== generation || options.signal?.aborted) throw stale();
    let response;
    try {
      response = await raw(typeof path === 'function' ? path(current) : path, {
        ...options,
        token: current.accessToken,
      });
    } catch (error) {
      if (started !== generation || options.signal?.aborted) throw stale();
      if (error.status !== 401) throw error;
      const next =
        snapshot.session?.accessToken !== current.accessToken ? snapshot.session : await refresh();
      if (!next || started !== generation || options.signal?.aborted) throw stale();
      try {
        response = await raw(typeof path === 'function' ? path(next) : path, {
          ...options,
          token: next.accessToken,
        });
      } catch (retryError) {
        if (started === generation && retryError.status === 401) clear(messages.SESSION_EXPIRED);
        throw retryError;
      }
    }
    if (started !== generation || options.signal?.aborted) throw stale();
    return response;
  }

  async function login(email, password, { signal, reauthenticate = false } = {}) {
    if (ending) throw new AuthError(409, 'SESSION_BUSY');
    const expectedUser = reauthenticate ? snapshot.session?.userId : null;
    generation += 1;
    const started = generation;
    if (!reauthenticate) publish({ session: null, notice: '', error: '' });
    // An older refresh must finish setting its cookie before a new login starts.
    if (refreshing) await refreshing.promise.catch(() => null);
    if (started !== generation || signal?.aborted) throw stale();
    const next = await json(
      await raw(root + '/sessions', { method: 'POST', body: { email, password }, signal }),
      sessionSchema,
    );
    if (started !== generation || signal?.aborted) throw stale();
    publish({ session: next, ready: true, notice: '', error: '' });
    if (expectedUser && expectedUser !== next.userId) {
      publish({ notice: messages.ACCOUNT_CHANGED });
      throw new AuthError(409, 'ACCOUNT_CHANGED');
    }
    return next;
  }

  async function allPages(path, check, signal) {
    const started = generation;
    const items = [];
    const cursors = new Set();
    let cursor = null;
    do {
      const response = await request(
        root + path + (cursor ? '?cursor=' + encodeURIComponent(cursor) : ''),
        { signal },
      );
      const page = await json(response, pageSchema(check));
      if (started !== generation || signal?.aborted) throw stale();
      items.push(...page.items);
      cursor = page.nextCursor;
      if (cursor !== null && (cursors.has(cursor) || cursors.size >= 100))
        throw new AuthError(502, 'INVALID_RESPONSE');
      cursors.add(cursor);
    } while (cursor !== null);
    return items;
  }

  return {
    getSnapshot: () => snapshot,
    subscribe: (listener) => {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    initialize() {
      if (!initialization)
        initialization = refresh().catch((error) => {
          if (error.status === 401 && !snapshot.session) publish({ notice: '' });
          return null;
        });
      return initialization;
    },
    refresh,
    request,
    authenticate(...args) {
      const pending = login(...args);
      authenticating = pending;
      pending
        .finally(() => {
          if (authenticating === pending) authenticating = null;
        })
        .catch(() => {});
      return pending;
    },
    clear,
    async submit(path, body, signal) {
      const response = await raw(root + path, { method: 'POST', body, signal });
      if (response.status === 202)
        await json(response, (value) => record(value, ['status']) && value.status === 'ACCEPTED');
    },
    methods: (signal) => allPages('/methods', methodSchema, signal),
    sessions: (signal) => allPages('/sessions', summarySchema, signal),
    async changePassword(body, signal) {
      await request(root + '/password-changes', { method: 'POST', body, signal });
      clear('Đã đổi mật khẩu. Hãy đăng nhập lại bằng mật khẩu mới.');
    },
    async unlink(methodId, signal) {
      await request(root + '/methods/' + encodeURIComponent(methodId), {
        method: 'DELETE',
        signal,
      });
      clear('Đã gỡ phương thức đăng nhập. Hãy đăng nhập lại.');
    },
    async revoke(sessionId, signal) {
      await request(root + '/sessions/' + encodeURIComponent(sessionId), {
        method: 'DELETE',
        signal,
      });
      if (snapshot.session?.sessionId === sessionId) clear('Đã đăng xuất.');
    },
    async logout(signal) {
      if (ending) throw new AuthError(409, 'SESSION_BUSY');
      ending = true;
      try {
        const expectedUser = snapshot.session?.userId;
        if (authenticating) await authenticating.catch(() => null);
        if (!snapshot.session) throw new AuthError(401, 'SESSION_EXPIRED');
        if (snapshot.session.userId !== expectedUser || signal?.aborted) throw stale();
        const started = generation;
        // Other tabs can replace the shared cookie without changing this tab's access token.
        await refresh();
        if (started !== generation || signal?.aborted) throw stale();
        let revokedSessionId;
        await request(
          (current) => {
            revokedSessionId = current.sessionId;
            return root + '/sessions/' + encodeURIComponent(revokedSessionId);
          },
          { method: 'DELETE', signal },
        );
        if (snapshot.session?.sessionId !== revokedSessionId)
          throw new AuthError(409, 'SESSION_CHANGED');
        clear('Đã đăng xuất.');
      } finally {
        ending = false;
      }
    },
    async startLink(provider, signal) {
      const data = await json(
        await request(root + '/oauth/' + provider + '/link-requests', { method: 'POST', signal }),
        (value) =>
          record(value, ['authorizationUrl']) && typeof value.authorizationUrl === 'string',
      );
      const url = new URL(data.authorizationUrl);
      const allowed =
        provider === 'google'
          ? url.origin === 'https://accounts.google.com'
          : provider === 'github' &&
            url.origin === 'https://github.com' &&
            url.pathname === '/login/oauth/authorize';
      if (!allowed || url.username || url.password) throw new AuthError(502, 'INVALID_RESPONSE');
      return url.href;
    },
  };
}

export const authClient = createAuthClient();
