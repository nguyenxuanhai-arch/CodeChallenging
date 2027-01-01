import { useEffect, useRef, useState } from 'react';
import { useAuth } from '../hooks/AuthProvider';
import useAuthAction from '../hooks/useAuthAction';

export function Feedback({ busy, error, notice }) {
  return (
    <>
      <p role="status" aria-live="polite">
        {busy ? 'Đang xử lý…' : notice}
      </p>
      {error && (
        <p role="alert" className="account-error">
          {error}
        </p>
      )}
    </>
  );
}

export function Field({ label, name, type = 'text', autoComplete, hint, ...props }) {
  return (
    <div className="account-field">
      <label htmlFor={'auth-' + name}>{label}</label>
      <input
        id={'auth-' + name}
        name={name}
        type={type}
        autoComplete={autoComplete}
        required
        maxLength={type === 'email' ? 254 : type === 'password' ? 256 : 512}
        spellCheck={false}
        autoCapitalize="none"
        aria-describedby={hint ? 'auth-' + name + '-hint' : undefined}
        {...props}
      />
      {hint && <small id={'auth-' + name + '-hint'}>{hint}</small>}
    </div>
  );
}

export function LoginForm({ reauthenticate = false, onSuccess }) {
  const { client } = useAuth();
  const action = useAuthAction();
  const formRef = useRef(null);
  useEffect(() => {
    if (action.error) formRef.current?.querySelector('input')?.focus();
  }, [action.error]);
  function submit(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const data = new FormData(form);
    action.run(async (signal) => {
      await client.authenticate(data.get('email'), data.get('password'), {
        signal,
        reauthenticate,
      });
      form.reset();
      onSuccess?.();
      return reauthenticate
        ? 'Đã xác minh lại. Bạn có thể tiếp tục liên kết hoặc gỡ phương thức.'
        : 'Đã đăng nhập.';
    });
  }
  return (
    <form ref={formRef} onSubmit={submit} aria-busy={action.busy}>
      <Field label="Email" name="email" type="email" autoComplete="username" />
      <Field label="Mật khẩu" name="password" type="password" autoComplete="current-password" />
      <Feedback {...action} />
      <button className="account-primary" disabled={action.busy}>
        {reauthenticate ? 'Xác minh lại' : 'Đăng nhập'}
      </button>
    </form>
  );
}

const screens = {
  register: {
    path: '/registrations',
    email: true,
    password: true,
    button: 'Đăng ký',
    success:
      'Đã nhận yêu cầu. Nếu đủ điều kiện, thư xác minh sẽ được gửi đến email của bạn. Nhập mã trong cùng trình duyệt này.',
  },
  verify: {
    path: '/email-verifications',
    proof: true,
    button: 'Xác minh email',
    success: 'Đã xác minh email. Bạn có thể đăng nhập.',
  },
  forgot: {
    path: '/password-resets',
    email: true,
    button: 'Gửi mã khôi phục',
    success: 'Nếu tài khoản đủ điều kiện, bạn sẽ nhận được thư hướng dẫn khôi phục mật khẩu.',
  },
  reset: {
    path: '/password-reset-confirmations',
    proof: true,
    password: true,
    button: 'Đặt lại mật khẩu',
    success: 'Đã đặt lại mật khẩu. Hãy đăng nhập bằng mật khẩu mới.',
  },
  password: { password: true, current: true, button: 'Đổi mật khẩu' },
};

export function AccountForm({ view }) {
  const { client } = useAuth();
  const action = useAuthAction();
  const [mismatch, setMismatch] = useState(false);
  const config = screens[view];
  const formRef = useRef(null);
  useEffect(() => {
    if (action.error) formRef.current?.querySelector('input')?.focus();
  }, [action.error]);
  function submit(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const data = new FormData(form);
    if (config.password && data.get('password') !== data.get('confirmPassword')) {
      setMismatch(true);
      form.elements.confirmPassword.focus();
      return;
    }
    setMismatch(false);
    const body = {};
    if (config.email) body.email = data.get('email');
    if (config.proof) body.proof = data.get('proof');
    if (config.password)
      body[view === 'register' ? 'password' : 'newPassword'] = data.get('password');
    if (config.current) body.currentPassword = data.get('currentPassword');
    action.run(async (signal) => {
      if (view === 'password') await client.changePassword(body, signal);
      else await client.submit(config.path, body, signal);
      if (!signal.aborted) form.reset();
      return config.success;
    });
  }
  return (
    <form ref={formRef} onSubmit={submit} aria-busy={action.busy}>
      {config.email && (
        <Field
          label="Email"
          name="email"
          type="email"
          autoComplete={view === 'register' ? 'username' : 'email'}
        />
      )}
      {config.proof && (
        <Field
          label="Mã xác minh"
          name="proof"
          autoComplete="one-time-code"
          hint={
            view === 'verify'
              ? 'Dùng mã từ lần đăng ký gần nhất, trong cùng trình duyệt.'
              : 'Nhập mã trong thư khôi phục mật khẩu.'
          }
        />
      )}
      {config.current && (
        <Field
          label="Mật khẩu hiện tại"
          name="currentPassword"
          type="password"
          autoComplete="current-password"
        />
      )}
      {config.password && (
        <>
          <Field
            label={view === 'register' ? 'Mật khẩu' : 'Mật khẩu mới'}
            name="password"
            type="password"
            autoComplete="new-password"
          />
          <Field
            label="Nhập lại mật khẩu"
            name="confirmPassword"
            type="password"
            autoComplete="new-password"
            aria-invalid={mismatch || undefined}
            aria-describedby={mismatch ? 'auth-password-mismatch' : undefined}
            onChange={() => setMismatch(false)}
          />
          {mismatch && (
            <p id="auth-password-mismatch" className="account-error" role="alert">
              Hai mật khẩu chưa khớp.
            </p>
          )}
        </>
      )}
      <Feedback {...action} />
      <button className="account-primary" disabled={action.busy}>
        {config.button}
      </button>
    </form>
  );
}
