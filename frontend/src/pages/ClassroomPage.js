import { useEffect, useMemo, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import {
  createActions,
  listClasses,
  listMembers,
  loadClass,
} from '../features/classroom/classroomApi';
import { useAuth } from '../features/auth';
import ClassroomDetail from '../features/classroom/ClassroomDetail';
import './ClassroomPage.css';

const message = (error) =>
  error instanceof TypeError ? 'Không kết nối được dịch vụ. Hãy thử lại.' : error.message;

function ClassroomWorkspace({ session, client, onEnd }) {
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
  const token = useMemo(() => (path, options) => client.request(path, options), [client]);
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
      await client.logout();
      onEnd('Đã đăng xuất.');
    } catch {
      setActionError('Chưa thu hồi được phiên trên máy chủ. Hãy thử đăng xuất lại.');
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
          {selected && ready && (
            <Link to={'/classes/' + encodeURIComponent(selected) + '/labs'}>Mở Lab của lớp</Link>
          )}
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
  const { session, ready, client, notice } = useAuth();
  const onEnd = useMemo(() => (next) => client.clear(next), [client]);

  return (
    <div className="classroom-shell">
      <a className="classroom-skip" href="#classroom-main">
        Đến nội dung chính
      </a>
      <header className="classroom-top">
        <Link to="/">CodeChallenging</Link>
        <span>Không gian giảng dạy</span>
        <Link to="/auth">Tài khoản và phiên</Link>
      </header>
      <main id="classroom-main" className="classroom-content" tabIndex={-1}>
        {!ready ? (
          <p role="status">Đang kiểm tra phiên…</p>
        ) : session ? (
          <ClassroomWorkspace
            key={session.sessionId}
            session={session}
            client={client}
            onEnd={onEnd}
          />
        ) : (
          <>
            <h1>Quản lý lớp</h1>
            {notice && <p role="status">{notice}</p>}
            <p>Đăng nhập để xem các lớp bạn được phép truy cập.</p>
            <Link to="/auth">Đăng nhập</Link>
          </>
        )}
      </main>
    </div>
  );
}
