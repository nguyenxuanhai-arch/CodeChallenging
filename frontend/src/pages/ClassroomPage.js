import { useEffect, useMemo, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import {
  createActions,
  listClasses,
  listMembers,
  loadClass,
  signIn,
  signOut,
} from '../features/classroom/classroomApi';
import ClassroomDetail from '../features/classroom/ClassroomDetail';
import './ClassroomPage.css';

const message = (error) =>
  error instanceof TypeError ? 'Không kết nối được dịch vụ. Hãy thử lại.' : error.message;

function SignIn({ onSignIn, notice }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const active = useRef(null);
  const email = useRef(null);

  useEffect(() => () => active.current?.abort(), []);

  async function submit(event) {
    event.preventDefault();
    if (active.current) return;
    const form = event.currentTarget;
    const values = new FormData(form);
    const request = new AbortController();
    active.current = request;
    setBusy(true);
    setError('');
    try {
      const session = await signIn(values.get('email'), values.get('password'), request.signal);
      if (request.signal.aborted) return;
      form.reset();
      onSignIn(session);
    } catch (failure) {
      if (!request.signal.aborted) {
        setError(message(failure));
        email.current?.focus();
      }
    } finally {
      if (!request.signal.aborted) setBusy(false);
      active.current = null;
    }
  }

  return (
    <section className="classroom-signin" aria-labelledby="classroom-login">
      <h2 id="classroom-login">Đăng nhập</h2>
      {notice && <p role="status">{notice}</p>}
      <form onSubmit={submit}>
        <label>
          Email
          <input
            ref={email}
            name="email"
            type="email"
            autoComplete="username"
            spellCheck={false}
            required
          />
        </label>
        <label>
          Mật khẩu
          <input name="password" type="password" autoComplete="current-password" required />
        </label>
        {error && (
          <p className="classroom-error" role="alert">
            {error}
          </p>
        )}
        <button className="classroom-primary" type="submit" disabled={busy}>
          {busy ? 'Đang đăng nhập…' : 'Đăng nhập'}
        </button>
      </form>
    </section>
  );
}

function ClassroomWorkspace({ session, onEnd }) {
  const [params, setParams] = useSearchParams();
  const selected = params.get('class');
  const view = params.get('view') === 'members' ? 'members' : 'invites';
  const [reload, setReload] = useState(0);
  const [classes, setClasses] = useState({ items: [], nextCursor: null, mayCreate: false });
  const [classesError, setClassesError] = useState('');
  const [detail, setDetail] = useState(null);
  const [detailError, setDetailError] = useState('');
  const [loaded, setLoaded] = useState(false);
  const [busy, setBusy] = useState(false);
  const [pageLoading, setPageLoading] = useState(false);
  const [feedback, setFeedback] = useState('');
  const [actionError, setActionError] = useState('');
  const gate = useRef(false);
  const currentClass = useRef(selected);
  const alive = useRef(true);
  const pages = useRef(null);
  const token = session.accessToken;
  const actions = useMemo(() => createActions(token), [token]);

  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
      pages.current?.abort();
    };
  }, []);

  useEffect(() => {
    const request = new AbortController();
    listClasses(token, null, request.signal)
      .then(({ data, mayCreate }) => {
        if (request.signal.aborted) return;
        setClasses({ ...data, mayCreate });
        setClassesError('');
        setLoaded(true);
      })
      .catch((failure) => {
        if (request.signal.aborted) return;
        if (failure.status === 401) onEnd('Phiên đã hết hạn. Đăng nhập để tiếp tục.');
        else setClassesError(message(failure));
        setLoaded(true);
      });
    return () => request.abort();
  }, [token, reload, onEnd]);

  useEffect(() => {
    currentClass.current = selected;
    const request = new AbortController();
    if (selected) {
      loadClass(token, selected, request.signal)
        .then((next) => {
          if (request.signal.aborted) return;
          setDetail(next);
          setDetailError('');
        })
        .catch((failure) => {
          if (request.signal.aborted) return;
          if (failure.status === 401) onEnd('Phiên đã hết hạn. Đăng nhập để tiếp tục.');
          else {
            setDetail(null);
            setDetailError(message(failure));
          }
        });
    }
    return () => request.abort();
  }, [selected, token, reload, onEnd]);

  function openClass(id) {
    pages.current?.abort();
    setPageLoading(false);
    setActionError('');
    setDetailError('');
    setParams({ class: id, view: 'invites' });
  }

  async function more(kind) {
    if (pages.current) return;
    const request = new AbortController();
    pages.current = request;
    setPageLoading(true);
    setActionError('');
    try {
      const result =
        kind === 'classes'
          ? await listClasses(token, classes.nextCursor, request.signal)
          : await listMembers(token, selected, detail.cursor, request.signal);
      if (request.signal.aborted) return;
      if (kind === 'classes') {
        setClasses((prior) => ({
          items: [...prior.items, ...result.data.items],
          nextCursor: result.data.nextCursor,
          mayCreate: result.mayCreate,
        }));
      } else if (currentClass.current === selected) {
        setDetail((prior) => ({
          ...prior,
          members: [...prior.members, ...result.data.items],
          cursor: result.data.nextCursor,
        }));
      }
    } catch (failure) {
      if (!request.signal.aborted) setActionError(message(failure));
    } finally {
      if (pages.current === request) {
        pages.current = null;
        if (alive.current) setPageLoading(false);
      }
    }
  }

  async function mutate(path, options, text, after) {
    if (gate.current) return;
    gate.current = true;
    setBusy(true);
    setFeedback('');
    setActionError('');
    try {
      const data = await actions(path, options);
      if (!alive.current) return;
      setFeedback(text);
      after?.(data);
      setReload((value) => value + 1);
    } catch (failure) {
      if (!alive.current) return;
      if (failure.status === 401) onEnd('Phiên đã hết hạn. Đăng nhập để tiếp tục.');
      else {
        setActionError(message(failure));
        if (failure.status === 412) setReload((value) => value + 1);
      }
    } finally {
      gate.current = false;
      if (alive.current) setBusy(false);
    }
  }

  function create(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const title = new FormData(form).get('title');
    mutate('/classes', { body: { title } }, 'Đã tạo lớp.', (created) => {
      form.reset();
      openClass(created.classId);
    });
  }

  async function endSession() {
    try {
      await signOut(session);
      onEnd('Đã đăng xuất.');
    } catch {
      onEnd('Đã xóa phiên trên trang này. Chưa xác nhận thu hồi phiên ở máy chủ.');
    }
  }

  const ready = detail?.data.classId === selected;
  return (
    <>
      <div className="classroom-heading">
        <h1>Quản lý lớp</h1>
        <button type="button" onClick={endSession}>
          Đăng xuất
        </button>
      </div>
      <div role="status" className="classroom-status">
        {feedback}
      </div>
      {actionError && (
        <p className="classroom-error" role="alert">
          {actionError}
        </p>
      )}
      <div className="classroom-board">
        <aside className="classroom-index" aria-labelledby="classroom-list">
          <h2 id="classroom-list">Lớp của tôi</h2>
          {classes.mayCreate && !classesError && (
            <form onSubmit={create}>
              <label>
                Tên lớp
                <input name="title" autoComplete="off" required maxLength={240} />
              </label>
              <button className="classroom-primary" type="submit" disabled={busy}>
                Tạo lớp
              </button>
            </form>
          )}
          {!loaded && <p role="status">Đang tải lớp…</p>}
          {classesError && (
            <p role="alert">
              {classesError}{' '}
              <button type="button" onClick={() => setReload((value) => value + 1)}>
                Tải lại lớp
              </button>
            </p>
          )}
          {loaded && !classesError && classes.items.length === 0 && <p>Chưa có lớp nào.</p>}
          <nav aria-label="Chọn lớp">
            <ul>
              {classes.items.map((item) => (
                <li key={item.classId}>
                  <Link
                    aria-current={selected === item.classId ? 'page' : undefined}
                    to={`?class=${encodeURIComponent(item.classId)}&view=invites`}
                    onClick={() => {
                      setDetailError('');
                      setActionError('');
                    }}
                  >
                    {item.title}
                    {item.state === 'ARCHIVED' && <small>Đã lưu trữ</small>}
                  </Link>
                </li>
              ))}
            </ul>
          </nav>
          {classes.nextCursor && (
            <button type="button" disabled={pageLoading} onClick={() => more('classes')}>
              Xem thêm lớp
            </button>
          )}
        </aside>
        <section className="classroom-main" aria-label="Chi tiết lớp">
          {!selected && <p>Chọn lớp để quản lý mã mời và thành viên.</p>}
          {selected && !ready && !detailError && <p role="status">Đang tải chi tiết lớp…</p>}
          {selected && detailError && (
            <p role="alert">
              {detailError}{' '}
              <button type="button" onClick={() => setReload((value) => value + 1)}>
                Tải lại chi tiết
              </button>
            </p>
          )}
          {selected && ready && (
            <ClassroomDetail
              key={selected}
              detail={detail}
              view={view}
              busy={busy}
              mutate={mutate}
              pageLoading={pageLoading}
              actionError={actionError}
              onMore={() => more('members')}
            />
          )}
        </section>
      </div>
    </>
  );
}

export default function ClassroomPage() {
  const [session, setSession] = useState(null);
  const [notice, setNotice] = useState('');
  const onEnd = useMemo(
    () => (next) => {
      setSession(null);
      setNotice(next);
    },
    [],
  );

  return (
    <div className="classroom-shell">
      <a className="classroom-skip" href="#classroom-main">
        Đến nội dung chính
      </a>
      <header className="classroom-top">
        <Link to="/">CodeChallenging</Link>
        <span>Không gian giảng dạy</span>
      </header>
      <main id="classroom-main" className="classroom-content" tabIndex={-1}>
        {session ? (
          <ClassroomWorkspace key={session.sessionId} session={session} onEnd={onEnd} />
        ) : (
          <>
            <h1>Quản lý lớp</h1>
            <SignIn onSignIn={setSession} notice={notice} />
          </>
        )}
      </main>
    </div>
  );
}
