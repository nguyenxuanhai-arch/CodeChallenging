import { useState } from 'react';
import { Dialog, DialogBackdrop, DialogPanel, DialogTitle } from '@headlessui/react';
import { Link } from 'react-router-dom';

const formatter = new Intl.DateTimeFormat('vi-VN', { dateStyle: 'medium', timeStyle: 'short' });
const states = {
  ACTIVE: 'Đang hiệu lực',
  EXPIRED: 'Hết hạn',
  REVOKED: 'Đã thu hồi',
  CLASS_ARCHIVED: 'Lớp đã lưu trữ',
  REMOVED: 'Đã thu hồi quyền',
  LEFT: 'Đã rời lớp',
};

function Groups({ groups, selected = [] }) {
  if (!groups.length) return <p>Chưa có nhóm.</p>;
  return (
    <fieldset className="classroom-checks">
      <legend>Nhóm</legend>
      {groups.map((group) => (
        <label key={group.groupId}>
          <input
            type="checkbox"
            name="groupIds"
            value={group.groupId}
            defaultChecked={selected.includes(group.groupId)}
          />
          {group.name}
        </label>
      ))}
    </fieldset>
  );
}

function Confirmation({ action, busy, error, onClose, onSubmit }) {
  return (
    <Dialog open={Boolean(action)} onClose={busy ? () => {} : onClose} className="classroom-dialog">
      <DialogBackdrop className="classroom-backdrop" />
      <div className="classroom-dialog-position">
        <DialogPanel className="classroom-dialog-panel">
          <DialogTitle as="h2">{action?.title}</DialogTitle>
          <p>{action?.copy}</p>
          {error && (
            <p className="classroom-error" role="alert">
              {error}
            </p>
          )}
          <form onSubmit={onSubmit}>
            {action?.reason && (
              <label>
                Lý do
                <textarea name="reason" autoComplete="off" rows={3} maxLength={500} required />
              </label>
            )}
            <div className="classroom-actions">
              <button type="button" onClick={onClose} disabled={busy} data-autofocus>
                Quay lại
              </button>
              <button className="classroom-danger" type="submit" disabled={busy}>
                {action?.submit}
              </button>
            </div>
          </form>
        </DialogPanel>
      </div>
    </Dialog>
  );
}

export default function ClassroomDetail({
  detail,
  view,
  busy,
  mutate,
  pageLoading,
  onMore,
  actionError,
}) {
  const [newInvite, setNewInvite] = useState(null);
  const [edit, setEdit] = useState(null);
  const [confirm, setConfirm] = useState(null);
  const [formMessage, setFormMessage] = useState('');
  const current = detail.data;
  const open = current.state === 'ACTIVE';
  const base = `/classes/${current.classId}`;
  const groupNames = new Map(detail.groups.map((group) => [group.groupId, group.name]));

  function issue(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const expires = new Date(new FormData(form).get('expiresAt'));
    setFormMessage('');
    if (!Number.isFinite(expires.getTime()) || expires <= new Date()) {
      setFormMessage('Chọn thời điểm hết hạn trong tương lai.');
      form.elements.expiresAt.focus();
      return;
    }
    mutate(
      `${base}/invitations`,
      { body: { expiresAt: expires.toISOString() } },
      'Đã phát mã mời.',
      (data) => {
        setNewInvite(data);
        form.reset();
      },
    );
  }

  function createGroup(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const name = new FormData(form).get('name');
    mutate(`${base}/groups`, { body: { name } }, 'Đã tạo nhóm.', () => form.reset());
  }

  function assign(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const values = new FormData(form);
    const groupIds = values.getAll('groupIds');
    setFormMessage('');
    if (!groupIds.length) {
      setFormMessage('Chọn ít nhất một nhóm phụ trách.');
      form.querySelector('input[name="groupIds"]')?.focus();
      return;
    }
    const body = { userId: values.get('userId').trim(), groupIds, reason: values.get('reason') };
    mutate(`${base}/teaching-assistant-assignments`, { body }, 'Đã phân công trợ giảng.', () =>
      form.reset(),
    );
  }

  function update(event, member) {
    event.preventDefault();
    const form = event.currentTarget;
    const values = new FormData(form);
    const groupIds = values.getAll('groupIds');
    setFormMessage('');
    if (member.role === 'TEACHING_ASSISTANT' && !groupIds.length) {
      setFormMessage('Chọn ít nhất một nhóm hoặc dùng thao tác thu hồi trợ giảng.');
      return;
    }
    mutate(
      `${base}/memberships/${member.membershipId}`,
      {
        method: 'PUT',
        etag: `"${member.revision}"`,
        body: { role: member.role, state: 'ACTIVE', groupIds, reason: values.get('reason') },
      },
      'Đã cập nhật nhóm.',
      () => setEdit(null),
    );
  }

  function submitConfirmation(event) {
    event.preventDefault();
    if (!confirm) return;
    const reason = new FormData(event.currentTarget).get('reason');
    const close = () => setConfirm(null);
    if (confirm.kind === 'archive') {
      mutate(
        `${base}/archivals`,
        { body: { reason }, etag: detail.etag },
        'Đã lưu trữ lớp.',
        () => {
          setNewInvite(null);
          close();
        },
      );
    } else if (confirm.kind === 'invite') {
      mutate(
        `${base}/invitations/${confirm.id}`,
        { method: 'DELETE' },
        'Đã thu hồi mã mời.',
        () => {
          if (newInvite?.invitationId === confirm.id) setNewInvite(null);
          close();
        },
      );
    } else {
      const member = confirm.member;
      mutate(
        `${base}/memberships/${member.membershipId}`,
        {
          method: 'PUT',
          etag: `"${member.revision}"`,
          body: { role: member.role, state: 'REMOVED', groupIds: [], reason },
        },
        'Đã thu hồi quyền trợ giảng.',
        close,
      );
    }
  }

  return (
    <>
      <header className="classroom-record">
        <div>
          <h2>{current.title}</h2>
          <p>{open ? 'Đang hoạt động' : 'Đã lưu trữ'}</p>
        </div>
        {detail.mayManage && open && (
          <button
            type="button"
            onClick={() =>
              setConfirm({
                kind: 'archive',
                title: 'Lưu trữ lớp',
                copy: 'Lớp giữ lại lịch sử. Sau khi lưu trữ, giảng viên chỉ có thể thu hồi mã và quyền đã cấp.',
                reason: true,
                submit: 'Lưu trữ lớp',
              })
            }
          >
            Lưu trữ lớp
          </button>
        )}
      </header>
      {!detail.mayManage ? (
        <p>Bạn không có quyền quản lý lớp này.</p>
      ) : (
        <>
          <nav className="classroom-tabs" aria-label="Quản lý lớp">
            <Link
              aria-current={view === 'invites' ? 'page' : undefined}
              to={`?class=${current.classId}&view=invites`}
            >
              Mã mời
            </Link>
            <Link
              aria-current={view === 'members' ? 'page' : undefined}
              to={`?class=${current.classId}&view=members`}
            >
              Nhóm và thành viên
            </Link>
          </nav>
          {formMessage && (
            <p className="classroom-error" role="alert">
              {formMessage}
            </p>
          )}
          {view === 'invites' ? (
            <section aria-labelledby="classroom-invites">
              <h3 id="classroom-invites">Mã mời sinh viên</h3>
              {open && (
                <form className="classroom-inline" onSubmit={issue}>
                  <label>
                    Hết hạn lúc
                    <input type="datetime-local" name="expiresAt" autoComplete="off" required />
                  </label>
                  <button className="classroom-primary" type="submit" disabled={busy}>
                    Phát mã mời
                  </button>
                </form>
              )}
              {newInvite && open && (
                <div className="classroom-issued" role="status">
                  <span>Mã vừa phát</span>
                  <code translate="no">{newInvite.code}</code>
                  <span>Hết hạn {formatter.format(new Date(newInvite.expiresAt))}</span>
                </div>
              )}
              {detail.invites.length === 0 ? (
                <p>Chưa có mã mời.</p>
              ) : (
                <ul className="classroom-rows">
                  {detail.invites.map((invite) => (
                    <li key={invite.invitationId}>
                      <div>
                        <strong>{states[invite.state]}</strong>
                        <span>Hết hạn {formatter.format(new Date(invite.expiresAt))}</span>
                      </div>
                      {(invite.state === 'ACTIVE' || invite.state === 'CLASS_ARCHIVED') && (
                        <button
                          type="button"
                          disabled={busy}
                          onClick={() =>
                            setConfirm({
                              kind: 'invite',
                              id: invite.invitationId,
                              title: 'Thu hồi mã mời',
                              copy: 'Mã sẽ ngừng nhận thành viên mới. Thành viên đã vào lớp vẫn giữ quyền.',
                              submit: 'Thu hồi mã',
                            })
                          }
                        >
                          Thu hồi mã
                        </button>
                      )}
                    </li>
                  ))}
                </ul>
              )}
            </section>
          ) : (
            <section aria-labelledby="classroom-roster">
              <h3 id="classroom-roster">Nhóm và thành viên</h3>
              {open && (
                <div className="classroom-forms">
                  <form onSubmit={createGroup}>
                    <h4>Tạo nhóm</h4>
                    <label>
                      Tên nhóm
                      <input name="name" autoComplete="off" required maxLength={120} />
                    </label>
                    <button type="submit" disabled={busy}>
                      Tạo nhóm
                    </button>
                    {detail.groups.length > 0 && (
                      <ul className="classroom-group-list">
                        {detail.groups.map((group) => (
                          <li key={group.groupId}>{group.name}</li>
                        ))}
                      </ul>
                    )}
                  </form>
                  <form onSubmit={assign}>
                    <h4>Phân công trợ giảng</h4>
                    <label>
                      Mã người dùng
                      <input
                        name="userId"
                        autoComplete="off"
                        spellCheck={false}
                        required
                        maxLength={36}
                        pattern="[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
                      />
                    </label>
                    <Groups groups={detail.groups} />
                    <label>
                      Lý do
                      <input name="reason" autoComplete="off" required maxLength={500} />
                    </label>
                    <button
                      className="classroom-primary"
                      type="submit"
                      disabled={busy || !detail.groups.length}
                    >
                      Phân công
                    </button>
                  </form>
                </div>
              )}
              {detail.members.length === 0 ? (
                <p>Chưa có thành viên.</p>
              ) : (
                <ul className="classroom-rows">
                  {detail.members.map((member) => (
                    <li key={member.membershipId}>
                      <div>
                        <strong>{member.role === 'STUDENT' ? 'Sinh viên' : 'Trợ giảng'}</strong>
                        <code translate="no">{member.userId}</code>
                        <span>
                          {states[member.state]} ·{' '}
                          {member.groupIds.map((id) => groupNames.get(id) || id).join(', ') ||
                            'Chưa có nhóm'}
                        </span>
                      </div>
                      {member.state === 'ACTIVE' && (
                        <div className="classroom-actions">
                          {open && edit !== member.membershipId && (
                            <button type="button" onClick={() => setEdit(member.membershipId)}>
                              Đổi nhóm
                            </button>
                          )}
                          {member.role === 'TEACHING_ASSISTANT' && (
                            <button
                              type="button"
                              onClick={() =>
                                setConfirm({
                                  kind: 'assistant',
                                  member,
                                  title: 'Thu hồi quyền trợ giảng',
                                  copy: 'Trợ giảng sẽ mất quyền với các nhóm được phân công ở lớp này.',
                                  reason: true,
                                  submit: 'Thu hồi quyền',
                                })
                              }
                            >
                              Thu hồi quyền
                            </button>
                          )}
                        </div>
                      )}
                      {open && member.state === 'REMOVED' && edit !== member.membershipId && (
                        <button type="button" onClick={() => setEdit(member.membershipId)}>
                          Cấp lại quyền
                        </button>
                      )}
                      {open && edit === member.membershipId && (
                        <form key={member.revision} onSubmit={(event) => update(event, member)}>
                          <Groups groups={detail.groups} selected={member.groupIds} />
                          <label>
                            Lý do thay đổi
                            <input name="reason" autoComplete="off" required maxLength={500} />
                          </label>
                          <div className="classroom-actions">
                            <button type="button" onClick={() => setEdit(null)}>
                              Hủy
                            </button>
                            <button className="classroom-primary" type="submit" disabled={busy}>
                              Lưu nhóm
                            </button>
                          </div>
                        </form>
                      )}
                    </li>
                  ))}
                </ul>
              )}
              {detail.cursor && (
                <button type="button" disabled={pageLoading} onClick={onMore}>
                  Xem thêm thành viên
                </button>
              )}
            </section>
          )}
          <Confirmation
            action={confirm}
            error={actionError}
            busy={busy}
            onClose={() => setConfirm(null)}
            onSubmit={submitConfirmation}
          />
        </>
      )}
    </>
  );
}
