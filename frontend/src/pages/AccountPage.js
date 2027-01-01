import { useEffect, useRef } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { CodeXml } from 'lucide-react';
import { useAuth } from '../features/auth';
import { AccountForm, Feedback, LoginForm } from '../features/auth/components/AccountForms';
import AccountSecurity from '../features/auth/components/AccountSecurity';
import useProviderFlow from '../features/auth/hooks/useProviderFlow';
import useAuthAction from '../features/auth/hooks/useAuthAction';
import './AccountPage.css';

const views = {
  login: ['Đăng nhập', 'Tiếp tục học với tài khoản của bạn.'],
  register: ['Tạo tài khoản', 'Đăng ký bằng email và xác minh trong cùng trình duyệt.'],
  verify: ['Xác minh email', 'Nhập mã được gửi đến email của bạn.'],
  forgot: ['Quên mật khẩu', 'Yêu cầu mã để khôi phục quyền truy cập tài khoản.'],
  reset: ['Đặt lại mật khẩu', 'Dùng mã khôi phục để đặt mật khẩu mới.'],
  password: ['Đổi mật khẩu', 'Sau khi đổi, bạn cần đăng nhập lại trên các phiên.'],
  security: ['Tài khoản và bảo mật', 'Quản lý cách đăng nhập và các phiên của bạn.'],
};

export default function AccountPage() {
  const { session, ready, notice, error, client } = useAuth();
  const [params, setParams] = useSearchParams();
  const requested = params.get('view');
  const view = Object.hasOwn(views, requested) ? requested : session ? 'security' : 'login';
  const needsSession = view === 'security' || view === 'password';
  const selected = !session && needsSession ? 'login' : view;
  const heading = useRef(null);
  const provider = useProviderFlow(client);
  const action = useAuthAction();
  useEffect(() => {
    if (session && (view === 'login' || view === 'register'))
      setParams({ view: 'security' }, { replace: true });
  }, [session, view, setParams]);
  useEffect(() => {
    document.title = views[selected][0] + ' · CodeChallenging';
    heading.current?.focus();
  }, [selected]);

  return (
    <div className="account-shell">
      <a className="account-skip" href="#account-main">
        Đến nội dung chính
      </a>
      <header className="account-header">
        <Link className="account-brand" to="/practice">
          <CodeXml aria-hidden="true" size={23} />
          CodeChallenging
        </Link>
        <nav aria-label="Điều hướng chính">
          <Link to="/practice">Luyện tập</Link>
          <Link to="/classes">Lớp học</Link>
          <Link to="/auth" aria-current="page">
            Tài khoản
          </Link>
        </nav>
      </header>
      <main
        id="account-main"
        className={'account-main' + (session && selected === 'security' ? ' account-wide' : '')}
      >
        <div className="account-heading">
          <h1 ref={heading} tabIndex={-1}>
            {views[selected][0]}
          </h1>
          <p>{views[selected][1]}</p>
        </div>
        {!ready && <p role="status">Đang kiểm tra phiên đăng nhập…</p>}
        {ready && (
          <>
            {notice && (
              <p role="status" className="account-notice">
                {notice}
              </p>
            )}
            {error && (
              <p role="alert" className="account-error">
                {error}{' '}
                <button type="button" onClick={() => action.run(() => client.refresh())}>
                  Kiểm tra lại phiên
                </button>
              </p>
            )}
            {session && (
              <div className="account-user-nav">
                <nav aria-label="Thiết lập tài khoản">
                  <Link
                    to="/auth?view=security"
                    aria-current={selected === 'security' ? 'page' : undefined}
                  >
                    Bảo mật và phiên
                  </Link>
                  <Link
                    to="/auth?view=password"
                    aria-current={selected === 'password' ? 'page' : undefined}
                  >
                    Đổi mật khẩu
                  </Link>
                </nav>
                <button
                  type="button"
                  disabled={action.busy}
                  onClick={() =>
                    action.run(async (signal) => {
                      await client.logout(signal);
                    })
                  }
                >
                  Đăng xuất
                </button>
              </div>
            )}
            {selected === 'security' && session ? (
              <AccountSecurity key={session.sessionId} />
            ) : (
              <div className="account-form-panel" key={selected + (session?.sessionId || '')}>
                {selected === 'login' ? (
                  <LoginForm onSuccess={() => setParams({ view: 'security' })} />
                ) : (
                  <AccountForm view={selected} />
                )}
                {['login', 'register'].includes(selected) && (
                  <>
                    <p className="account-divider">Hoặc tiếp tục với</p>
                    <div className="account-provider-buttons">
                      <button
                        type="button"
                        disabled={provider.pending}
                        onClick={() => provider.start('google')}
                      >
                        Google
                      </button>
                      <button
                        type="button"
                        disabled={provider.pending}
                        onClick={() => provider.start('github')}
                      >
                        GitHub
                      </button>
                    </div>
                  </>
                )}
                <nav className="account-form-links" aria-label="Hỗ trợ tài khoản">
                  {selected !== 'login' && <Link to="/auth?view=login">Về đăng nhập</Link>}
                  {selected === 'login' && (
                    <>
                      <Link to="/auth?view=forgot">Quên mật khẩu?</Link>
                      <Link to="/auth?view=register">Tạo tài khoản</Link>
                    </>
                  )}
                  {selected === 'register' && <Link to="/auth?view=verify">Đã có mã xác minh</Link>}
                  {selected === 'verify' && (
                    <Link to="/auth?view=register">Đăng ký lại để nhận mã mới</Link>
                  )}
                  {selected === 'forgot' && <Link to="/auth?view=reset">Đã có mã khôi phục</Link>}
                  {selected === 'reset' && <Link to="/auth?view=forgot">Yêu cầu mã mới</Link>}
                </nav>
              </div>
            )}
            <Feedback
              busy={provider.pending || action.busy}
              error={provider.error || action.error}
              notice={provider.notice}
            />
            {provider.pending && (
              <button type="button" onClick={provider.cancel}>
                Hủy đăng nhập
              </button>
            )}
          </>
        )}
      </main>
    </div>
  );
}
