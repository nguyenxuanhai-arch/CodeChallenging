import { useEffect, useState } from 'react';
import { Dialog, DialogBackdrop, DialogPanel, DialogTitle } from '@headlessui/react';
import { useAuth } from '../hooks/AuthProvider';
import useAuthAction from '../hooks/useAuthAction';
import useProviderFlow from '../hooks/useProviderFlow';
import { Feedback, LoginForm } from './AccountForms';

const names = { EMAIL: 'Email và mật khẩu', GOOGLE: 'Google', GITHUB: 'GitHub' };
const time = (value) =>
  new Intl.DateTimeFormat('vi-VN', { dateStyle: 'medium', timeStyle: 'short' }).format(
    new Date(value),
  );

export default function AccountSecurity() {
  const { client, session } = useAuth();
  const [data, setData] = useState(null);
  const [error, setError] = useState('');
  const [reload, setReload] = useState(0);
  const [confirmation, setConfirmation] = useState(null);
  const action = useAuthAction();
  const provider = useProviderFlow(client, async () => {
    setReload((value) => value + 1);
  });

  useEffect(() => {
    const controller = new AbortController();
    setData(null);
    setError('');
    Promise.all([client.methods(controller.signal), client.sessions(controller.signal)])
      .then(([methods, sessions]) => {
        if (!controller.signal.aborted) setData({ methods, sessions });
      })
      .catch((failure) => {
        if (!controller.signal.aborted && failure.name !== 'AbortError')
          setError(failure instanceof TypeError ? 'Không kết nối được dịch vụ.' : failure.message);
      });
    return () => controller.abort();
  }, [client, reload]);

  function confirm() {
    const target = confirmation;
    action.run(async (signal) => {
      if (target.kind === 'method') await client.unlink(target.id, signal);
      else await client.revoke(target.id, signal);
      if (!signal.aborted) {
        setConfirmation(null);
        setReload((value) => value + 1);
      }
      return 'Đã thu hồi phiên đã chọn.';
    });
  }

  return (
    <div className="account-security">
      <section aria-labelledby="account-methods">
        <h2 id="account-methods">Phương thức đăng nhập</h2>
        <p>Liên kết thêm cách đăng nhập vào cùng tài khoản. Email trùng không tự gộp tài khoản.</p>
        {!data && !error && <p role="status">Đang tải phương thức và phiên…</p>}
        {error && (
          <p role="alert" className="account-error">
            {error}{' '}
            <button type="button" onClick={() => setReload((value) => value + 1)}>
              Tải lại
            </button>
          </p>
        )}
        {data && (
          <>
            {data.methods.length === 0 && (
              <p>Chưa nhận được phương thức đăng nhập. Hãy tải lại trước khi thay đổi.</p>
            )}
            <ul className="account-list">
              {data.methods.map((item) => (
                <li key={item.methodId}>
                  <div>
                    <strong>{names[item.provider]}</strong>
                    <small>Đã liên kết {time(item.linkedAt)}</small>
                  </div>
                  <button
                    type="button"
                    disabled={action.busy || provider.pending || data.methods.length <= 1}
                    aria-label={'Gỡ ' + names[item.provider]}
                    onClick={() =>
                      setConfirmation({
                        kind: 'method',
                        id: item.methodId,
                        label: names[item.provider],
                      })
                    }
                  >
                    Gỡ
                  </button>
                </li>
              ))}
            </ul>
            {data.methods.length === 1 && (
              <p className="account-help">Cần giữ phương thức cuối cùng để bạn có thể đăng nhập.</p>
            )}
            <div className="account-provider-buttons">
              {['google', 'github']
                .filter(
                  (name) => !data.methods.some((item) => item.provider === name.toUpperCase()),
                )
                .map((name) => (
                  <button
                    type="button"
                    key={name}
                    disabled={provider.pending || action.busy}
                    onClick={() => provider.start(name, true)}
                  >
                    Liên kết {names[name.toUpperCase()]}
                  </button>
                ))}
            </div>
          </>
        )}
        <Feedback busy={provider.pending} error={provider.error} notice={provider.notice} />
        {provider.pending && (
          <button type="button" onClick={provider.cancel}>
            Hủy liên kết
          </button>
        )}
        <details className="account-reauth">
          <summary>Xác minh lại tài khoản</summary>
          <p>
            Đăng nhập lại đúng tài khoản trong trình duyệt này trước khi liên kết hoặc gỡ phương
            thức. Việc làm mới phiên không thay thế bước xác minh.
          </p>
          <LoginForm reauthenticate />
          <p>Nếu dùng Google hoặc GitHub, xác minh lại bằng phương thức đã liên kết:</p>
          <div className="account-provider-buttons">
            {data?.methods
              .filter((item) => item.provider !== 'EMAIL')
              .map((item) => (
                <button
                  type="button"
                  key={item.methodId}
                  disabled={provider.pending}
                  onClick={() => provider.start(item.provider.toLowerCase())}
                >
                  Xác minh bằng {names[item.provider]}
                </button>
              ))}
          </div>
        </details>
      </section>
      <section aria-labelledby="account-sessions">
        <h2 id="account-sessions">Phiên đăng nhập</h2>
        <p>Đối chiếu thời gian đăng nhập để thu hồi phiên bạn không còn sử dụng.</p>
        {data && data.sessions.length === 0 && <p>Không có phiên nào trong kết quả trả về.</p>}
        <ul className="account-list">
          {data?.sessions.map((item, index) => (
            <li key={item.sessionId}>
              <div>
                <strong>
                  {item.sessionId === session.sessionId ? 'Phiên hiện tại' : 'Phiên ' + (index + 1)}
                </strong>
                <small>Đăng nhập {time(item.issuedAt)}</small>
                <small>Hết hạn {time(item.expiresAt)}</small>
              </div>
              <button
                type="button"
                disabled={action.busy || provider.pending}
                onClick={() =>
                  setConfirmation({
                    kind: 'session',
                    id: item.sessionId,
                    label:
                      item.sessionId === session.sessionId
                        ? 'phiên hiện tại'
                        : 'phiên đăng nhập đã chọn',
                  })
                }
              >
                Thu hồi
                <span className="account-sr-only">
                  {' '}
                  {item.sessionId === session.sessionId ? 'phiên hiện tại' : 'phiên ' + (index + 1)}
                </span>
              </button>
            </li>
          ))}
        </ul>
        {!confirmation && <Feedback {...action} />}
      </section>
      <Dialog
        open={Boolean(confirmation)}
        onClose={() => {
          if (!action.busy) setConfirmation(null);
        }}
        className="account-dialog"
      >
        <DialogBackdrop className="account-backdrop" />
        <div className="account-dialog-position">
          <DialogPanel className="account-dialog-panel">
            <DialogTitle>
              {confirmation?.kind === 'method'
                ? 'Gỡ phương thức đăng nhập?'
                : 'Thu hồi phiên đăng nhập?'}
            </DialogTitle>
            <p>
              {confirmation?.kind === 'method'
                ? `Gỡ ${confirmation.label} sẽ kết thúc các phiên hiện có. Bạn cần đăng nhập lại bằng phương thức còn lại.`
                : `Bạn sẽ kết thúc ${confirmation?.label}. Phiên khác vẫn được giữ.`}
            </p>
            <Feedback {...action} />
            <div className="account-provider-buttons">
              <button type="button" disabled={action.busy} onClick={() => setConfirmation(null)}>
                Hủy
              </button>
              <button
                className="account-primary"
                type="button"
                disabled={action.busy}
                onClick={confirm}
              >
                Xác nhận
              </button>
            </div>
          </DialogPanel>
        </div>
      </Dialog>
    </div>
  );
}
