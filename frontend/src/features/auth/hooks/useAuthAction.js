import { useEffect, useRef, useState } from 'react';

export default function useAuthAction() {
  const active = useRef(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  useEffect(() => () => active.current?.abort(), []);

  async function run(action) {
    if (active.current) return;
    const controller = new AbortController();
    active.current = controller;
    setBusy(true);
    setError('');
    setNotice('');
    try {
      const message = await action(controller.signal);
      if (!controller.signal.aborted && typeof message === 'string') setNotice(message);
    } catch (failure) {
      if (!controller.signal.aborted && failure.name !== 'AbortError') {
        setError(
          failure instanceof TypeError
            ? 'Không kết nối được dịch vụ. Hãy thử lại.'
            : failure.message,
        );
      }
    } finally {
      if (!controller.signal.aborted) setBusy(false);
      if (active.current === controller) active.current = null;
    }
  }
  return { busy, error, notice, run };
}
