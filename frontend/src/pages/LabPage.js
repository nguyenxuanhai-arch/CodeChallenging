import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useAuth } from '../features/auth';
import { createLabApi } from '../features/labs/labApi';
import LabWizard, { instant } from '../features/labs/LabWizard';
import './ClassroomPage.css';
import './LabPage.css';

const format = (value, zone) =>
  new Intl.DateTimeFormat('vi-VN', {
    timeZone: zone,
    dateStyle: 'medium',
    timeStyle: 'short',
  }).format(new Date(value));

function LabWorkspace({ client, classId }) {
  const api = useMemo(() => createLabApi(client, classId), [client, classId]);
  const [data, setData] = useState(null);
  const [error, setError] = useState('');
  const [errorField, setErrorField] = useState('');
  const [busy, setBusy] = useState(false);
  const [editor, setEditor] = useState(null);
  const [notice, setNotice] = useState('');
  const active = useRef(null);
  const inFlight = useRef(false);
  const title = useRef(null);
  const load = useCallback(
    async (signal) => {
      const response = await client.request('/api/v1/classes/' + encodeURIComponent(classId), {
        signal,
      });
      const clazz = await response.json();
      if (!clazz || typeof clazz.title !== 'string')
        throw new Error('Dữ liệu lớp chưa đúng định dạng.');
      const mayManage = response.headers.get('X-Classroom-Manage') === 'true';
      const labs = await api.labs(null, signal);
      const drafts = mayManage
        ? await api.drafts(null, signal)
        : { data: { items: [], nextCursor: null } };
      const members = mayManage
        ? await api.members(null, signal)
        : { data: { items: [], nextCursor: null } };
      if (!signal.aborted)
        setData({ clazz, mayManage, labs: labs.data, drafts: drafts.data, members: members.data });
    },
    [api, client, classId],
  );
  useEffect(() => {
    const abort = new AbortController();
    active.current = abort;
    setData(null);
    setEditor(null);
    setError('');
    setErrorField('');
    load(abort.signal).catch((e) => {
      if (!abort.signal.aborted) setError(e.message);
    });
    return () => {
      abort.abort();
      active.current?.abort();
    };
  }, [load]);

  async function run(action) {
    if (inFlight.current) return;
    const abort = new AbortController();
    active.current?.abort();
    active.current = abort;
    inFlight.current = true;
    setBusy(true);
    setError('');
    setErrorField('');
    try {
      await action(abort.signal);
    } catch (e) {
      if (!abort.signal.aborted) {
        setError(e.message || 'Không thể hoàn tất. Vui lòng thử lại.');
        setErrorField(e.fields?.[0] || '');
      }
    } finally {
      inFlight.current = false;
      if (!abort.signal.aborted) setBusy(false);
    }
  }
  async function more(kind, signal) {
    const page = await api[kind](data[kind].nextCursor, signal);
    setData((previous) => ({
      ...previous,
      [kind]: { ...page.data, items: [...previous[kind].items, ...page.data.items] },
    }));
  }
  function close() {
    setEditor(null);
    title.current?.focus();
    run(load);
  }
  return (
    <>
      <div className="lab-heading">
        <div>
          <Link to={'/classes?class=' + encodeURIComponent(classId)}>Về lớp học</Link>
          <h1 ref={title} tabIndex={-1}>
            {data ? data.clazz.title + ' · Lab' : 'Lab của lớp'}
          </h1>
        </div>
        {data?.mayManage && editor === null && (
          <button
            type="button"
            className="classroom-primary"
            onClick={() => {
              setEditor({ fresh: true });
              setError('');
            }}
          >
            Soạn Lab mới
          </button>
        )}
      </div>
      {notice && <p role="status">{notice}</p>}
      {error && (
        <p className="classroom-error" role="alert">
          {error}{' '}
          <button type="button" disabled={busy} onClick={() => run(load)}>
            Tải lại dữ liệu
          </button>
        </p>
      )}
      {!data && !error && <p role="status">Đang tải Lab…</p>}
      {data && editor !== null ? (
        <LabWizard
          key={editor.data?.draftId || 'new'}
          api={api}
          initial={editor.fresh ? null : editor}
          members={data.members.items}
          busy={busy}
          onRun={run}
          onClose={close}
          error={error}
          errorField={errorField}
          onAssigned={async (lab, signal) => {
            setEditor(null);
            setNotice('Đã giao ' + lab.title + '.');
            await load(signal);
          }}
        />
      ) : (
        data && (
          <>
            {data.mayManage && (
              <section className="lab-drafts">
                <h2>Nháp của lớp</h2>
                {!data.drafts.items.length && <p>Chưa có nháp.</p>}
                {data.drafts.items.map((draft) => (
                  <button
                    type="button"
                    key={draft.draftId}
                    disabled={busy}
                    onClick={() => {
                      setEditor({ data: draft, etag: '"' + draft.revision + '"' });
                      setError('');
                    }}
                  >
                    Tiếp tục soạn: {draft.input.title || 'Lab chưa có tên'}
                  </button>
                ))}
                {data.drafts.nextCursor && (
                  <button
                    type="button"
                    disabled={busy}
                    onClick={() => run((signal) => more('drafts', signal))}
                  >
                    Xem thêm nháp
                  </button>
                )}
              </section>
            )}
            <section aria-label="Lab đã giao">
              <h2>Lab đã giao</h2>
              {!data.labs.items.length && <p>Chưa có Lab trong phạm vi của bạn.</p>}
              {data.labs.items.map((lab) => (
                <article className="lab-record" key={lab.labId}>
                  <header>
                    <h3>{lab.title}</h3>
                    <p>
                      {lab.maxScore} điểm · {lab.items.length} bài
                    </p>
                  </header>
                  <dl>
                    <dt>Giờ mở</dt>
                    <dd>{format(lab.opensAt, lab.timeZone)}</dd>
                    <dt>Hạn nộp</dt>
                    <dd>{format(lab.deadlineAt, lab.timeZone)}</dd>
                    <dt>Múi giờ</dt>
                    <dd>{lab.timeZone}</dd>
                  </dl>
                  <ul>
                    {lab.items.map((item, i) => (
                      <li key={item.labItemId}>
                        Bài {i + 1} · {item.setup.mode} · {item.setup.maxScore} điểm ·{' '}
                        {item.setup.languages.join(', ')}
                        <ProblemLink client={client} item={item} />
                        <small>
                          Phiên bản: {item.setup.problemVersionId} · AI:{' '}
                          {item.setup.aiPolicy.policy.preset}
                        </small>
                      </li>
                    ))}
                  </ul>
                  <p className="lab-help">
                    Nộp muộn chỉ để luyện. Biên nhận từ máy chủ xác nhận lượt nộp.
                  </p>
                  {data.mayManage && (
                    <LabChanges
                      lab={lab}
                      members={data.members.items}
                      busy={busy}
                      onRun={run}
                      onReload={load}
                      api={api}
                    />
                  )}
                </article>
              ))}
              {data.labs.nextCursor && (
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => run((signal) => more('labs', signal))}
                >
                  Xem thêm Lab
                </button>
              )}
            </section>
          </>
        )
      )}
      {data?.mayManage && data.members.nextCursor && (
        <button
          type="button"
          disabled={busy}
          onClick={() => run((signal) => more('members', signal))}
        >
          Tải thêm người nhận
        </button>
      )}
    </>
  );
}

function ProblemLink({ client, item }) {
  const [statement, setStatement] = useState(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const abort = useRef(null);
  useEffect(() => () => abort.current?.abort(), []);
  async function read() {
    abort.current?.abort();
    const current = new AbortController();
    abort.current = current;
    setError('');
    setBusy(true);
    try {
      const response = await client.request(
        '/api/v1/problems/' +
          encodeURIComponent(item.setup.problemId) +
          '/versions/' +
          encodeURIComponent(item.setup.problemVersionId),
        { signal: current.signal },
      );
      const body = await response.json();
      if (
        !body ||
        typeof body.statement !== 'string' ||
        !Array.isArray(body.examples) ||
        !body.limits
      )
        throw new Error('Dữ liệu đề chưa đúng định dạng.');
      if (!current.signal.aborted) setStatement(body);
    } catch (e) {
      if (!current.signal.aborted) setError(e.message);
    } finally {
      if (!current.signal.aborted) setBusy(false);
    }
  }
  return (
    <div>
      <button type="button" disabled={busy} onClick={read}>
        {busy ? 'Đang tải đề…' : 'Đọc đúng phiên bản đề'}
      </button>
      {error && <p role="alert">{error}</p>}
      {statement && (
        <section aria-label="Nội dung đề đã giao">
          <h4>{statement.problem.title}</h4>
          <p style={{ whiteSpace: 'pre-wrap' }}>{statement.statement}</p>
          <p>{statement.inputSpec}</p>
          <p>{statement.outputSpec}</p>
          <p>{statement.constraints}</p>
          <p>
            Thời gian: {statement.limits.timeLimitMs} ms · Bộ nhớ: {statement.limits.memoryLimitMiB}{' '}
            MiB
          </p>
          {statement.examples.map((example, i) => (
            <div key={i}>
              <h5>Ví dụ {i + 1}</h5>
              <pre>{example.input}</pre>
              <pre>{example.output}</pre>
            </div>
          ))}
        </section>
      )}
    </div>
  );
}

function LabChanges({ lab, members, busy, onRun, onReload, api }) {
  const [deadline, setDeadline] = useState('');
  const [reason, setReason] = useState('');
  const [member, setMember] = useState('');
  const [restoreReason, setRestoreReason] = useState('');
  return (
    <details>
      <summary>Gia hạn và người nhận bổ sung</summary>
      <form
        autoComplete="off"
        onSubmit={(e) => {
          e.preventDefault();
          onRun(async (signal) => {
            await api.extend(lab, instant(deadline, lab.timeZone), reason, signal);
            await onReload(signal);
          });
        }}
      >
        <fieldset className="lab-controls" disabled={busy}>
          <h4>Gia hạn chung</h4>
          <label>
            Hạn mới theo múi giờ Lab
            <input
              name="newDeadline"
              autoComplete="off"
              type="datetime-local"
              value={deadline}
              onChange={(e) => setDeadline(e.target.value)}
              required
            />
          </label>
          <label>
            Lý do gia hạn
            <textarea
              name="extensionReason"
              autoComplete="off"
              value={reason}
              onChange={(e) => setReason(e.target.value)}
              required
              maxLength={500}
            />
          </label>
          <button type="submit" disabled={busy}>
            Lưu hạn mới
          </button>
        </fieldset>
      </form>
      <form
        autoComplete="off"
        onSubmit={(e) => {
          e.preventDefault();
          onRun(async (signal) => {
            await api.restore(lab.labId, member, restoreReason, signal);
            await onReload(signal);
          });
        }}
      >
        <fieldset className="lab-controls" disabled={busy}>
          <h4>Bổ sung hoặc khôi phục quyền Lab</h4>
          <label>
            Người nhận
            <select
              name="restoreMember"
              required
              value={member}
              onChange={(e) => setMember(e.target.value)}
            >
              <option value="">Chọn thành viên</option>
              {members
                .filter((m) => m.role === 'STUDENT' && m.state === 'ACTIVE')
                .map((m) => (
                  <option key={m.membershipId} value={m.membershipId}>
                    {m.userId}
                  </option>
                ))}
            </select>
          </label>
          <label>
            Lý do xác nhận
            <textarea
              required
              maxLength={500}
              name="restoreReason"
              autoComplete="off"
              value={restoreReason}
              onChange={(e) => setRestoreReason(e.target.value)}
            />
          </label>
          <button type="submit" disabled={busy}>
            Xác nhận quyền Lab
          </button>
          <p className="lab-help">Giữ hạn chung và lịch sử cũ. Lab hết hạn không nhận người mới.</p>
        </fieldset>
      </form>
    </details>
  );
}

export default function LabPage() {
  useEffect(() => {
    document.title = 'Lab của lớp · CodeChallenging';
  }, []);
  const { classId } = useParams();
  const { session, ready, client } = useAuth();
  return (
    <div className="classroom-shell">
      <a className="classroom-skip" href="#labs-main">
        Đến nội dung Lab
      </a>
      <header className="classroom-top">
        <Link to="/">CodeChallenging</Link>
        <Link to="/classes">Lớp học</Link>
        <Link to="/auth">Tài khoản</Link>
      </header>
      <main id="labs-main" className="classroom-content" tabIndex={-1}>
        {!ready ? (
          <p role="status">Đang kiểm tra phiên…</p>
        ) : session ? (
          <LabWorkspace key={session.sessionId + classId} client={client} classId={classId} />
        ) : (
          <>
            <h1>Lab của lớp</h1>
            <Link to="/auth">Đăng nhập để tiếp tục</Link>
          </>
        )}
      </main>
    </div>
  );
}
