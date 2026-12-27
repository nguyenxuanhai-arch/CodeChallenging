import {
  BookOpen,
  CalendarDays,
  ChevronRight,
  FlaskConical,
  GraduationCap,
  Users,
} from 'lucide-react';
import { classes, labs, submissions } from '../classFixtures';

const roleLabels = { student: 'Sinh viên', assistant: 'Trợ giảng', instructor: 'Giảng viên' };
const submissionLabels = { graded: 'Đã chấm', pending: 'Đang chấm' };

export default function ClassPreview({ currentClass, onClassChange, openDetail }) {
  const selected = classes.find((item) => item.id === currentClass);
  const student = selected?.role === 'student';
  const assistant = selected?.role === 'assistant';
  const instructor = selected?.role === 'instructor';
  const currentLabs = student || instructor ? (labs[currentClass] ?? []) : [];
  const activeLab = student ? currentLabs.find((lab) => lab.done < lab.total) : null;
  const scopedSubmissions =
    assistant && selected.groupId
      ? submissions.filter(
          (item) => item.classId === selected.id && item.groupId === selected.groupId,
        )
      : [];
  return (
    <div className="learning-preview-class-layout">
      <aside className="learning-preview-class-side">
        <label htmlFor="learning-preview-class">Lớp hiện tại</label>
        <select
          id="learning-preview-class"
          value={selected?.id ?? ''}
          onChange={(event) => onClassChange(event.target.value)}
        >
          {!selected && (
            <option value="" disabled>
              Chọn lớp
            </option>
          )}
          {classes.map((item) => (
            <option key={item.id} value={item.id}>
              {item.title}
            </option>
          ))}
        </select>
        {selected && (
          <div className="learning-preview-role" role="status">
            <GraduationCap size={17} aria-hidden="true" /> {roleLabels[selected.role]}
          </div>
        )}
        {(student || assistant || instructor) && (
          <div className="learning-preview-side-active">
            <BookOpen size={17} aria-hidden="true" />{' '}
            {assistant ? 'Bài nộp' : student ? 'Lab của tôi' : 'Quản lý Lab'}
          </div>
        )}
      </aside>
      <div className="learning-preview-content learning-preview-class-content">
        {!(student || assistant || instructor) ? (
          <div className="learning-preview-page-heading">
            <div>
              <h1>Lớp học</h1>
              <p>Không có quyền xem lớp này. Chọn lớp khác để tiếp tục.</p>
            </div>
          </div>
        ) : (
          <>
            <div className="learning-preview-page-heading">
              <div>
                <p className="learning-preview-breadcrumb">
                  Lớp học <ChevronRight size={14} aria-hidden="true" /> {selected.title}
                </p>
                <h1>{assistant ? 'Bài nộp' : student ? 'Tổng quan lớp học' : 'Quản lý Lab'}</h1>
              </div>
              {instructor && (
                <button
                  type="button"
                  className="learning-preview-primary"
                  onClick={() =>
                    openDetail(
                      'Tạo Lab',
                      'Thao tác minh họa dành cho giảng viên. Dữ liệu lớp được giữ nguyên.',
                    )
                  }
                >
                  Tạo Lab
                </button>
              )}
            </div>
            {assistant ? (
              <>
                <p className="learning-preview-scope">
                  <Users size={18} aria-hidden="true" /> Phạm vi phụ trách ·{' '}
                  {selected.groupLabel ?? 'Chưa được phân công'}
                </p>
                <section className="learning-preview-panel" aria-label="Bài nộp nhóm phụ trách">
                  <div className="learning-preview-section-title">
                    <h2>
                      {selected.groupLabel ? 'Bài nộp của ' + selected.groupLabel : 'Bài nộp'}
                    </h2>
                  </div>
                  {scopedSubmissions.length === 0 && (
                    <p className="learning-preview-state" role="status">
                      Chưa có bài nộp trong phạm vi phụ trách.
                    </p>
                  )}
                  <ul className="learning-preview-list">
                    {scopedSubmissions.map(({ id, learner, title, submittedAtLabel, status }) => (
                      <li key={id} className="learning-preview-lab-row">
                        <div>
                          <strong>{title}</strong>
                          <small>
                            Sinh viên {learner} · {submittedAtLabel}
                          </small>
                        </div>
                        <span className="learning-preview-tag">{submissionLabels[status]}</span>
                        <button
                          type="button"
                          className="learning-preview-button"
                          onClick={() =>
                            openDetail(
                              title,
                              'Bài nộp của sinh viên ' +
                                learner +
                                ' · ' +
                                selected.groupLabel +
                                ' · ' +
                                submissionLabels[status],
                            )
                          }
                        >
                          Xem bài
                        </button>
                      </li>
                    ))}
                  </ul>
                </section>
              </>
            ) : (
              <>
                {activeLab && (
                  <div className="learning-preview-resume">
                    <FlaskConical size={21} aria-hidden="true" />
                    <div>
                      <small>Lab đang làm · Hạn nộp {activeLab.due}</small>
                      <strong>{activeLab.title}</strong>
                    </div>
                    <button
                      type="button"
                      className="learning-preview-primary"
                      onClick={() =>
                        openDetail(
                          activeLab.title,
                          `Tiến độ minh họa · ${activeLab.done}/${activeLab.total} bài đã hoàn thành`,
                        )
                      }
                    >
                      Tiếp tục làm bài
                    </button>
                  </div>
                )}
                <section className="learning-preview-panel" aria-label="Danh sách Lab">
                  <div className="learning-preview-section-title">
                    <h2>{student ? 'Lab của tôi' : 'Danh sách Lab'}</h2>
                    <span>{currentLabs.length} Lab</span>
                  </div>
                  {currentLabs.length === 0 && (
                    <p className="learning-preview-state" role="status">
                      Chưa có Lab trong lớp này.
                    </p>
                  )}
                  <ul className="learning-preview-list">
                    {currentLabs.map((lab) => (
                      <li key={lab.id} className="learning-preview-lab-row">
                        <div>
                          <button
                            type="button"
                            className="learning-preview-link"
                            onClick={() =>
                              openDetail(lab.title, 'Lab ' + lab.id + ' · Hạn nộp ' + lab.due)
                            }
                          >
                            {lab.title}
                          </button>
                          <small>Lab {lab.id}</small>
                        </div>
                        <span className="learning-preview-deadline">
                          <CalendarDays size={15} aria-hidden="true" /> {lab.due}
                        </span>
                        <div className="learning-preview-progress">
                          <span>
                            {lab.done}/{lab.total} {student ? 'bài' : 'sinh viên'}
                          </span>
                          <progress
                            aria-label={'Tiến độ ' + lab.title}
                            value={lab.done}
                            max={lab.total}
                          />
                        </div>
                      </li>
                    ))}
                  </ul>
                </section>
              </>
            )}
          </>
        )}
      </div>
    </div>
  );
}
