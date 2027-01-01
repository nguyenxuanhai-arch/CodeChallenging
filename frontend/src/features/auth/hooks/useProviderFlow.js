import { useEffect, useRef, useState } from 'react';
import { AuthError } from '../api/authClient';

/** Provider credentials and callback parameters stay in the provider/server flow. */
export default function useProviderFlow(client, onComplete) {
  const active = useRef(null);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');

  useEffect(() => () => active.current?.stop(), []);

  function cancel() {
    active.current?.stop();
    setPending(false);
    setNotice('Đã hủy trên trình duyệt. Liên kết hiện có được giữ nguyên.');
  }

  function start(provider, link = false) {
    if (active.current) return;
    setError('');
    setNotice('');
    const popup = window.open(
      'about:blank',
      'auth-provider-flow-' + Date.now(),
      'popup,width=560,height=720',
    );
    if (!popup) {
      setError('Trình duyệt đã chặn cửa sổ đăng nhập. Hãy cho phép cửa sổ bật lên rồi thử lại.');
      return;
    }
    popup.opener = null;
    const controller = new AbortController();
    let timer;
    let checking = false;
    const stop = () => {
      controller.abort();
      window.clearInterval(timer);
      popup.close();
      if (active.current?.stop === stop) active.current = null;
    };
    active.current = { stop };
    setPending(true);
    const openedAt = Date.now();

    async function complete() {
      if (checking || controller.signal.aborted) return;
      if (popup.closed) {
        cancel();
        return;
      }
      if (Date.now() - openedAt > 300000) {
        stop();
        setPending(false);
        setError('Lượt xác minh đã hết thời gian. Hãy thử lại.');
        return;
      }
      let result;
      try {
        if (
          popup.location.origin !== window.location.origin ||
          popup.document.readyState !== 'complete'
        )
          return;
        if (popup.location.pathname === '/') result = 'complete';
        else if (popup.location.pathname.startsWith('/api/v1/auth/oauth/')) {
          const body = JSON.parse(popup.document.body.textContent);
          result = body.code === 'IDENTITY_CONFLICT' ? 'IDENTITY_CONFLICT' : 'PROVIDER_DENIED';
        }
      } catch {
        // The provider window is cross-origin until it returns to this application.
        return;
      }
      if (!result) return;
      checking = true;
      try {
        if (result !== 'complete') throw new AuthError(400, result);
        if (link) await onComplete?.();
        else await client.refresh();
        if (!controller.signal.aborted)
          setNotice(link ? 'Đã liên kết phương thức đăng nhập.' : 'Đã đăng nhập.');
      } catch (failure) {
        if (!controller.signal.aborted) setError(failure.message);
      } finally {
        if (!controller.signal.aborted) {
          stop();
          setPending(false);
        }
      }
    }

    Promise.resolve(
      link
        ? client.startLink(provider, controller.signal)
        : '/api/v1/auth/oauth/' + provider + '/authorize',
    )
      .then((url) => {
        if (controller.signal.aborted) return;
        popup.location.replace(url);
        timer = window.setInterval(complete, 400);
      })
      .catch((failure) => {
        if (controller.signal.aborted) return;
        stop();
        setPending(false);
        setError(failure.message);
      });
  }
  return { start, cancel, pending, error, notice };
}
