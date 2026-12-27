import { useState } from 'react';
import { NavLink, Outlet } from 'react-router-dom';
import { Dialog, DialogBackdrop, DialogPanel, DialogTitle } from '@headlessui/react';
import { CodeXml, GraduationCap, Moon, Sun, X } from 'lucide-react';
import './LearningPreviewLayout.css';

const previewPath = '/preview/cc-58';

const themeKey = 'cc58-theme';

function readTheme() {
  try {
    const stored = window.localStorage.getItem(themeKey);
    if (stored === 'light' || stored === 'dark') return stored;
  } catch {
    // Storage may be disabled by the browser.
  }
  return 'system';
}

export default function LearningPreviewLayout() {
  const [theme, setTheme] = useState(readTheme);
  const [detail, setDetail] = useState(null);

  function changeTheme() {
    const systemDark = window.matchMedia('(prefers-color-scheme: dark)').matches;
    const next = theme === 'dark' || (theme === 'system' && systemDark) ? 'light' : 'dark';
    setTheme(next);
    try {
      window.localStorage.setItem(themeKey, next);
    } catch {
      // The selected theme still applies until the page reloads.
    }
  }

  function openDetail(title, description, problemVersionId) {
    setDetail({ title, description, problemVersionId });
  }

  return (
    <div className="learning-preview" data-theme={theme}>
      <a className="learning-preview-skip" href="#learning-preview-main">
        Đến nội dung
      </a>
      <header className="learning-preview-header">
        <NavLink className="learning-preview-brand" to={previewPath}>
          <span>
            <CodeXml size={20} aria-hidden="true" />
          </span>{' '}
          CodeChallenging
        </NavLink>
        <nav aria-label="Điều hướng chính">
          <NavLink to={previewPath} end>
            <CodeXml size={17} aria-hidden="true" /> Luyện tập
          </NavLink>
          <NavLink to={previewPath + '/classes'}>
            <GraduationCap size={18} aria-hidden="true" /> Lớp học
          </NavLink>
        </nav>
        <div className="learning-preview-header-tools">
          <span className="learning-preview-demo">Dữ liệu mẫu</span>
          <button
            type="button"
            className="learning-preview-icon-button"
            onClick={changeTheme}
            aria-label="Đổi giao diện sáng tối"
            title="Đổi giao diện sáng tối"
          >
            {theme === 'dark' ? (
              <Sun size={18} aria-hidden="true" />
            ) : (
              <Moon size={18} aria-hidden="true" />
            )}
          </button>
        </div>
      </header>
      <main id="learning-preview-main" tabIndex={-1}>
        <Outlet context={openDetail} />
      </main>
      <Dialog
        open={Boolean(detail)}
        onClose={() => setDetail(null)}
        className="learning-preview-dialog learning-preview"
        data-theme={theme}
      >
        <DialogBackdrop className="learning-preview-backdrop" />
        <div className="learning-preview-dialog-position">
          {detail && (
            <DialogPanel className="learning-preview-dialog-panel">
              <button
                type="button"
                className="learning-preview-icon-button"
                aria-label="Đóng"
                onClick={() => setDetail(null)}
              >
                <X size={18} aria-hidden="true" />
              </button>
              <span className="learning-preview-demo">Dữ liệu mẫu</span>
              <DialogTitle>{detail.title}</DialogTitle>
              <p>{detail.description}</p>
              {detail.problemVersionId && <p>Phiên bản bài · {detail.problemVersionId}</p>}
            </DialogPanel>
          )}
        </div>
      </Dialog>
    </div>
  );
}
