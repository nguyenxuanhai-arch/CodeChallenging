import { useRef, useState } from 'react';
import { ArrowRight, CheckCircle2, Circle, Clock3, Search, RefreshCw } from 'lucide-react';
import { mockProgress, problemSummaries, topicLabels } from '../practiceFixtures';

const difficultyLabels = { EASY: 'Dễ', MEDIUM: 'Trung bình', HARD: 'Khó' };
const statusLabels = { solved: 'Đã giải', started: 'Đang làm', new: 'Chưa làm' };
const statusIcons = { solved: CheckCircle2, started: Clock3, new: Circle };
const normalize = (value) =>
  value.toLocaleLowerCase('vi').trim().normalize('NFD').replace(/\p{M}/gu, '').replace(/đ/g, 'd');

export default function PracticePreview({ filters, onFiltersChange, openDetail }) {
  const query = filters.q;
  const difficulty = Object.hasOwn(difficultyLabels, filters.difficulty) ? filters.difficulty : '';
  const topic = Object.hasOwn(topicLabels, filters.topic) ? filters.topic : '';
  const status = Object.hasOwn(statusLabels, filters.progress) ? filters.progress : '';
  const [scenario, setScenario] = useState('ready');
  const searchInput = useRef(null);
  const normalizedQuery = normalize(query);
  const topicNames = (problem) => problem.topics.map((id) => topicLabels[id] ?? id).join(', ');
  const progressOf = (problem) => mockProgress[problem.problemId] ?? 'new';
  const resumedProblem = problemSummaries.find((problem) => progressOf(problem) === 'started');
  const visible = problemSummaries.filter((problem) => {
    const match = normalize(problem.title + ' ' + topicNames(problem)).includes(normalizedQuery);
    return (
      match &&
      (!difficulty || difficulty === problem.difficulty) &&
      (!topic || problem.topics.includes(topic)) &&
      (!status || progressOf(problem) === status)
    );
  });
  function clearFilters() {
    onFiltersChange({ q: '', difficulty: '', topic: '', progress: '' });
    showResults();
  }

  function showResults() {
    setScenario('ready');
    searchInput.current?.focus();
  }

  function showProblem(problem) {
    openDetail(
      problem.title,
      difficultyLabels[problem.difficulty] + ' · ' + topicNames(problem),
      problem.problemVersionId,
    );
  }

  return (
    <div className="learning-preview-content">
      <div className="learning-preview-page-heading">
        <div>
          <h1>Luyện tập</h1>
          <p>Tìm bài lập trình theo chủ đề và độ khó.</p>
        </div>
        <label className="learning-preview-scenario">
          Trạng thái demo
          <select value={scenario} onChange={(event) => setScenario(event.target.value)}>
            <option value="ready">Có dữ liệu</option>
            <option value="loading">Đang tải</option>
            <option value="empty">Rỗng</option>
            <option value="error">Lỗi tải</option>
          </select>
        </label>
      </div>
      {resumedProblem && (
        <div className="learning-preview-resume">
          <Clock3 size={21} aria-hidden="true" />
          <div>
            <small>Tiếp tục luyện tập</small>
            <strong>{resumedProblem.title}</strong>
          </div>
          <button
            type="button"
            className="learning-preview-primary"
            onClick={() => showProblem(resumedProblem)}
          >
            Tiếp tục <ArrowRight size={16} aria-hidden="true" />
          </button>
        </div>
      )}
      <section className="learning-preview-panel" aria-label="Danh sách bài lập trình">
        <div className="learning-preview-filters">
          <label className="learning-preview-search">
            <Search size={18} aria-hidden="true" />
            <input
              ref={searchInput}
              type="search"
              aria-label="Tìm bài lập trình"
              placeholder="Tìm bài lập trình"
              value={query}
              onChange={(event) => onFiltersChange({ q: event.target.value })}
            />
          </label>
          <select
            aria-label="Độ khó"
            value={difficulty}
            onChange={(event) => onFiltersChange({ difficulty: event.target.value })}
          >
            <option value="">Độ khó</option>
            {Object.entries(difficultyLabels).map(([key, label]) => (
              <option key={key} value={key}>
                {label}
              </option>
            ))}
          </select>
          <select
            aria-label="Chủ đề"
            value={topic}
            onChange={(event) => onFiltersChange({ topic: event.target.value })}
          >
            <option value="">Chủ đề</option>
            {Object.entries(topicLabels).map(([id, label]) => (
              <option key={id} value={id}>
                {label}
              </option>
            ))}
          </select>
          <select
            aria-label="Tiến độ"
            value={status}
            onChange={(event) => onFiltersChange({ progress: event.target.value })}
          >
            <option value="">Tiến độ</option>
            {Object.entries(statusLabels).map(([key, label]) => (
              <option value={key} key={key}>
                {label}
              </option>
            ))}
          </select>
        </div>
        {scenario === 'loading' && (
          <div className="learning-preview-state" role="status">
            <strong>Đang tải danh sách bài…</strong>
            <div className="learning-preview-skeleton" aria-hidden="true">
              <i />
              <i />
              <i />
              <i />
            </div>
          </div>
        )}
        {scenario === 'error' && (
          <div className="learning-preview-state">
            <strong role="alert">Không tải được danh sách bài</strong>
            <p>Kiểm tra kết nối rồi thử lại.</p>
            <button type="button" className="learning-preview-primary" onClick={showResults}>
              <RefreshCw size={16} aria-hidden="true" /> Thử lại
            </button>
          </div>
        )}
        {(scenario === 'empty' || (scenario === 'ready' && !visible.length)) && (
          <div className="learning-preview-state">
            <strong role="status">Không tìm thấy bài phù hợp</strong>
            <p>Thử từ khóa khác hoặc xóa bộ lọc.</p>
            <button type="button" className="learning-preview-button" onClick={clearFilters}>
              Xóa bộ lọc
            </button>
          </div>
        )}
        {scenario === 'ready' && visible.length > 0 && (
          <div className="learning-preview-results">
            <div className="learning-preview-table-head" aria-hidden="true">
              <span>Trạng thái</span>
              <span>Bài lập trình</span>
              <span>Độ khó</span>
              <span>Chủ đề</span>
            </div>
            <ul className="learning-preview-list">
              {visible.map((problem) => {
                const state = progressOf(problem);
                const Icon = statusIcons[state];
                return (
                  <li className="learning-preview-problem-row" key={problem.problemId}>
                    <span
                      className={'learning-preview-status learning-preview-' + state}
                      title={statusLabels[state]}
                    >
                      <Icon size={18} aria-hidden="true" />
                      <span className="learning-preview-sr">{statusLabels[state]}</span>
                    </span>
                    <button
                      type="button"
                      className="learning-preview-link"
                      onClick={() => showProblem(problem)}
                    >
                      {problem.title}
                    </button>
                    <span
                      className={
                        'learning-preview-tag learning-preview-' + problem.difficulty.toLowerCase()
                      }
                    >
                      {difficultyLabels[problem.difficulty]}
                    </span>
                    <span className="learning-preview-topic">{topicNames(problem)}</span>
                  </li>
                );
              })}
            </ul>
            <div className="learning-preview-count" role="status">
              {visible.length} bài lập trình
            </div>
          </div>
        )}
      </section>
    </div>
  );
}
