import { useEffect, useRef, useState } from 'react';

const steps = ['Chọn bài', 'Chấm và AI', 'Lịch giao', 'Xem trước'];
const empty = {
  title: '',
  opensAt: '',
  deadlineAt: '',
  timeZone: 'Asia/Ho_Chi_Minh',
  audienceMembershipIds: [],
  items: [],
  maxScore: '10',
};
const displayDate = (value, timeZone) =>
  value
    ? new Intl.DateTimeFormat('vi-VN', {
        timeZone,
        dateStyle: 'medium',
        timeStyle: 'short',
      }).format(new Date(value))
    : 'Chưa chọn';
const policy = (preset) => ({
  preset,
  allowedFunctions:
    preset === 'OFF'
      ? []
      : preset === 'LIMITED'
        ? ['AI-01', 'AI-02', 'AI-03']
        : ['AI-01', 'AI-02', 'AI-03', 'AI-04'],
  maxHintLevel: preset === 'OFF' ? 0 : preset === 'LIMITED' ? 2 : 3,
  reason: 'Cấu hình lúc giao Lab',
});
const local = (instant, zone) => {
  if (!instant) return '';
  const parts = Object.fromEntries(
    new Intl.DateTimeFormat('sv-SE', {
      timeZone: zone,
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      hourCycle: 'h23',
    })
      .formatToParts(new Date(instant))
      .map((p) => [p.type, p.value]),
  );
  return `${parts.year}-${parts.month}-${parts.day}T${parts.hour}:${parts.minute}`;
};
// Explicit ISO offset prevents the browser's device zone from changing the chosen deadline.
function instant(value, zone) {
  return value ? new Date(value + (zone === 'UTC' ? 'Z' : '+07:00')).toISOString() : null;
}

export default function LabWizard({
  api,
  initial,
  members,
  busy,
  onRun,
  onClose,
  onAssigned,
  errorField = '',
  error = '',
}) {
  const [input, setInput] = useState(() => ({
    ...empty,
    ...Object.fromEntries(
      Object.entries(initial?.data.input || {}).filter(([, value]) => value !== null),
    ),
  }));
  const [draft, setDraft] = useState(initial);
  const savedInput = useRef(
    JSON.stringify(
      initial
        ? {
            ...empty,
            ...Object.fromEntries(
              Object.entries(initial.data.input).filter(([, value]) => value !== null),
            ),
          }
        : empty,
    ),
  );
  const dirty = JSON.stringify(input) !== savedInput.current;
  const [step, setStep] = useState(0);
  const [version, setVersion] = useState('');
  const [catalog, setCatalog] = useState({ items: [], nextCursor: null, loaded: false });
  const [notice, setNotice] = useState('');
  const heading = useRef(null);
  const form = useRef(null);
  useEffect(() => {
    heading.current?.focus();
  }, [step]);
  useEffect(() => {
    if (!errorField) return;
    const targetStep =
      errorField.startsWith('items') || errorField === 'maxScore'
        ? 1
        : ['opensAt', 'deadlineAt', 'timeZone'].includes(errorField)
          ? 2
          : 0;
    setStep(targetStep);
  }, [errorField, error]);
  useEffect(() => {
    if (errorField) form.current?.querySelector(`[name="${errorField}"]`)?.focus();
  }, [step, errorField, error]);
  useEffect(() => {
    const warn = (event) => {
      if (dirty) {
        event.preventDefault();
        event.returnValue = '';
      }
    };
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [dirty]);
  const patch = (change) => setInput((v) => ({ ...v, ...change }));
  const itemPatch = (index, change) =>
    patch({ items: input.items.map((v, i) => (i === index ? { ...v, ...change } : v)) });
  async function save(signal) {
    if (draft && !dirty) return draft;
    const saved = await api.save(draft, input, signal);
    savedInput.current = JSON.stringify(input);
    setDraft(saved);
    setNotice('Đã lưu nháp trên máy chủ.');
    return saved;
  }
  const total = input.items.reduce((sum, i) => sum + Number(i.maxScore || 0), 0);
  return (
    <section className="lab-editor" aria-busy={busy}>
      <div className="lab-heading">
        <h2 tabIndex={-1} ref={heading}>
          {steps[step]}
        </h2>
        <button
          type="button"
          onClick={() => {
            if (!dirty || window.confirm('Phần chưa lưu sẽ bị bỏ. Về danh sách Lab?')) onClose();
          }}
          disabled={busy}
        >
          Về danh sách Lab
        </button>
      </div>
      <ol className="lab-steps" aria-label="Các bước giao Lab">
        {steps.map((name, i) => (
          <li key={name} aria-current={i === step ? 'step' : undefined}>
            <button type="button" disabled={busy} onClick={() => setStep(i)}>
              {name}
            </button>
          </li>
        ))}
      </ol>
      <form
        autoComplete="off"
        ref={form}
        onSubmit={(e) => {
          e.preventDefault();
          if (busy) return;
          if (step < 3) setStep(step + 1);
          else
            onRun(async (signal) => {
              const saved = await save(signal);
              const result = await api.publish(saved, signal);
              await onAssigned(result.data, signal);
            });
        }}
      >
        <fieldset className="lab-controls" disabled={busy}>
          <div className="lab-edit-grid">
            <div>
              {step === 0 && (
                <>
                  <label>
                    Tên Lab
                    <input
                      name="title"
                      autoComplete="off"
                      maxLength={240}
                      value={input.title || ''}
                      onChange={(e) => patch({ title: e.target.value })}
                      required
                    />
                  </label>
                  <fieldset>
                    <legend>Thêm phiên bản bài</legend>
                    <button
                      type="button"
                      disabled={busy || (catalog.loaded && !catalog.nextCursor)}
                      onClick={() =>
                        onRun(async (signal) => {
                          const page = await api.problems(catalog.nextCursor, signal);
                          setCatalog({
                            ...page.data,
                            loaded: true,
                            items: [...catalog.items, ...page.data.items],
                          });
                        })
                      }
                    >
                      {catalog.loaded && !catalog.nextCursor
                        ? 'Đã tải hết bài công khai'
                        : catalog.loaded
                          ? 'Tải thêm bài công khai'
                          : 'Chọn từ bài công khai'}
                    </button>
                    {catalog.items.length > 0 && (
                      <label>
                        Bài công khai
                        <select
                          name="catalogVersion"
                          value={
                            catalog.items.some((p) => p.problemVersionId === version) ? version : ''
                          }
                          onChange={(e) => setVersion(e.target.value)}
                        >
                          <option value="">Chọn bài và phiên bản</option>
                          {catalog.items.map((p) => (
                            <option key={p.problemVersionId} value={p.problemVersionId}>
                              {p.title}
                            </option>
                          ))}
                        </select>
                      </label>
                    )}
                    <label>
                      Mã phiên bản đề
                      <input
                        name="problemVersion"
                        autoComplete="off"
                        spellCheck={false}
                        value={version}
                        onChange={(e) => setVersion(e.target.value)}
                      />
                    </label>
                    <button
                      type="button"
                      disabled={busy || !version.trim()}
                      onClick={() =>
                        onRun(async (signal) => {
                          const { data } = await api.metadata(version.trim(), signal);
                          patch({
                            items: [
                              ...input.items,
                              {
                                problemVersionId: data.problemVersionId,
                                mode: 'ALL_OR_NOTHING',
                                maxScore: '1',
                                languages: data.languages,
                                aiPolicy: policy('LIMITED'),
                                weights: [],
                              },
                            ],
                          });
                          setVersion('');
                          setNotice(
                            `Đã thêm ${data.title}. Nhóm test: ${data.groupKeys.join(', ') || 'chưa có'}.`,
                          );
                        })
                      }
                    >
                      Kiểm tra và thêm bài
                    </button>
                    <p className="lab-help">
                      Mã phiên bản lấy từ ngân hàng bài tập. Chỉ thêm đề bạn được phép giao.
                    </p>
                  </fieldset>
                  <fieldset name="audienceMembershipIds" tabIndex={-1}>
                    <legend>Người nhận Lab</legend>
                    {members
                      .filter((m) => m.role === 'STUDENT' && m.state === 'ACTIVE')
                      .map((m) => (
                        <label className="lab-check" key={m.membershipId}>
                          <input
                            type="checkbox"
                            name="audienceMembershipIds"
                            checked={input.audienceMembershipIds.includes(m.membershipId)}
                            onChange={(e) =>
                              patch({
                                audienceMembershipIds: e.target.checked
                                  ? [...input.audienceMembershipIds, m.membershipId]
                                  : input.audienceMembershipIds.filter(
                                      (id) => id !== m.membershipId,
                                    ),
                              })
                            }
                          />
                          {m.userId}
                        </label>
                      ))}
                    {!members.some((m) => m.role === 'STUDENT' && m.state === 'ACTIVE') && (
                      <p>
                        Chưa có sinh viên đang hoạt động. Kiểm tra thành viên trong trang lớp trước
                        khi giao.
                      </p>
                    )}
                  </fieldset>
                </>
              )}
              {step === 1 && (
                <>
                  <label>
                    Điểm tối đa Lab
                    <input
                      name="maxScore"
                      autoComplete="off"
                      inputMode="decimal"
                      value={input.maxScore || ''}
                      onChange={(e) => patch({ maxScore: e.target.value })}
                      required
                    />
                  </label>
                  {input.items.map((item, i) => (
                    <fieldset
                      key={`${item.problemVersionId}-${i}`}
                      name={`items[${i}]`}
                      tabIndex={-1}
                    >
                      <legend>
                        Bài {i + 1} · {item.problemVersionId}
                      </legend>
                      <label>
                        Chế độ chấm
                        <select
                          name={`items[${i}].mode`}
                          value={item.mode}
                          onChange={(e) => itemPatch(i, { mode: e.target.value, weights: [] })}
                        >
                          <option>ALL_OR_NOTHING</option>
                          <option>PARTIAL</option>
                          <option>SUBTASK</option>
                        </select>
                      </label>
                      <label>
                        Điểm bài
                        <input
                          inputMode="decimal"
                          name={`items[${i}].maxScore`}
                          autoComplete="off"
                          value={item.maxScore}
                          onChange={(e) => itemPatch(i, { maxScore: e.target.value })}
                          required
                        />
                      </label>
                      <fieldset>
                        <legend>Ngôn ngữ được nộp</legend>
                        {['C', 'CPP', 'JAVA', 'PYTHON'].map((language) => (
                          <label key={language} className="lab-check">
                            <input
                              type="checkbox"
                              name={`items[${i}].languages`}
                              checked={item.languages.includes(language)}
                              onChange={(e) =>
                                itemPatch(i, {
                                  languages: e.target.checked
                                    ? [...item.languages, language]
                                    : item.languages.filter((l) => l !== language),
                                })
                              }
                            />
                            {language}
                          </label>
                        ))}
                      </fieldset>
                      {item.mode === 'SUBTASK' && (
                        <SubtaskWeights
                          namePrefix={`items[${i}]`}
                          api={api}
                          item={item}
                          busy={busy}
                          onRun={onRun}
                          onChange={(weights) => itemPatch(i, { weights })}
                        />
                      )}
                      <label>
                        Chính sách AI
                        <select
                          name={`items[${i}].aiPolicy`}
                          value={item.aiPolicy.preset}
                          onChange={(e) => itemPatch(i, { aiPolicy: policy(e.target.value) })}
                        >
                          <option value="OFF">Tắt AI</option>
                          <option value="LIMITED">Giới hạn</option>
                          <option value="EXTENDED">Mở rộng</option>
                        </select>
                      </label>
                      <fieldset disabled={item.aiPolicy.preset === 'OFF'}>
                        <legend>Chức năng được phép</legend>
                        {['AI-01', 'AI-02', 'AI-03', 'AI-04'].map((code) => (
                          <label key={code} className="lab-check">
                            <input
                              type="checkbox"
                              name={`items[${i}].aiPolicy.allowedFunctions`}
                              checked={item.aiPolicy.allowedFunctions.includes(code)}
                              onChange={(e) =>
                                itemPatch(i, {
                                  aiPolicy: {
                                    ...item.aiPolicy,
                                    allowedFunctions: e.target.checked
                                      ? [...item.aiPolicy.allowedFunctions, code]
                                      : item.aiPolicy.allowedFunctions.filter((f) => f !== code),
                                    maxHintLevel:
                                      code === 'AI-02' && !e.target.checked
                                        ? 0
                                        : item.aiPolicy.maxHintLevel,
                                  },
                                })
                              }
                            />
                            {code}
                          </label>
                        ))}
                        <label>
                          Trần gợi ý
                          <select
                            name={`items[${i}].aiPolicy.maxHintLevel`}
                            disabled={!item.aiPolicy.allowedFunctions.includes('AI-02')}
                            value={item.aiPolicy.maxHintLevel}
                            onChange={(e) =>
                              itemPatch(i, {
                                aiPolicy: {
                                  ...item.aiPolicy,
                                  maxHintLevel: Number(e.target.value),
                                },
                              })
                            }
                          >
                            {[0, 1, 2, 3].map((level) => (
                              <option key={level} value={level}>
                                {level}
                              </option>
                            ))}
                          </select>
                        </label>
                      </fieldset>
                      <button
                        type="button"
                        disabled={busy}
                        onClick={() =>
                          patch({ items: input.items.filter((_, index) => index !== i) })
                        }
                      >
                        Bỏ bài {i + 1}
                      </button>
                    </fieldset>
                  ))}
                  {!input.items.length && <p>Quay lại bước Chọn bài để thêm ít nhất một bài.</p>}
                </>
              )}
              {step === 2 && (
                <>
                  <label>
                    Múi giờ hiển thị
                    <select
                      name="timeZone"
                      value={input.timeZone || 'Asia/Ho_Chi_Minh'}
                      onChange={(e) => patch({ timeZone: e.target.value })}
                    >
                      <option value="Asia/Ho_Chi_Minh">Việt Nam (UTC+7)</option>
                      <option value="UTC">UTC</option>
                    </select>
                  </label>
                  <label>
                    Giờ mở
                    <input
                      name="opensAt"
                      type="datetime-local"
                      value={local(input.opensAt, input.timeZone)}
                      onChange={(e) => patch({ opensAt: instant(e.target.value, input.timeZone) })}
                      required
                    />
                  </label>
                  <label>
                    Hạn nộp
                    <input
                      name="deadlineAt"
                      type="datetime-local"
                      value={local(input.deadlineAt, input.timeZone)}
                      onChange={(e) =>
                        patch({ deadlineAt: instant(e.target.value, input.timeZone) })
                      }
                      required
                    />
                  </label>
                  <p>
                    Sau khi mở, chỉ gia hạn chung trước khi hết hạn. Lượt muộn chỉ dùng để luyện.
                  </p>
                </>
              )}
              {step === 3 && (
                <>
                  <h3>{input.title || 'Lab chưa có tên'}</h3>
                  <p>
                    {input.audienceMembershipIds.length} người nhận · {input.items.length} bài
                  </p>
                  <p>
                    Mở: {displayDate(input.opensAt, input.timeZone)}
                    <br />
                    Hạn: {displayDate(input.deadlineAt, input.timeZone)}
                    <br />
                    Múi giờ: {input.timeZone}
                  </p>
                  <p>
                    Khi giao, phiên bản đề, bộ test và cấu hình chấm sẽ được cố định. Máy chủ kiểm
                    tra lại toàn bộ cấu hình và quyền.
                  </p>
                  {input.items.map((item, i) => (
                    <p key={i}>
                      Bài {i + 1}: {item.problemVersionId} · {item.mode} · {item.maxScore} điểm · AI{' '}
                      {item.aiPolicy.preset}
                    </p>
                  ))}
                </>
              )}
            </div>
            <aside className="lab-summary">
              <h3>Cấu hình đang soạn</h3>
              <p className="lab-total">
                {new Intl.NumberFormat('vi-VN').format(total)} / {input.maxScore || '—'}{' '}
                <span>điểm</span>
              </p>
              <p>
                {input.items.length} bài · {input.audienceMembershipIds.length} người nhận
              </p>
              {Number(input.maxScore) !== total && (
                <p role="status">Tổng điểm bài chưa bằng điểm Lab.</p>
              )}
              <p>{draft ? 'Đã có bản nháp trên máy chủ.' : 'Chưa lưu nháp.'}</p>
              <p className="lab-help">
                Chưa giao cho sinh viên. Quay lại các bước để chỉnh trước khi giao.
              </p>
            </aside>
          </div>
          {errorField && (
            <p className="classroom-error" role="alert">
              {error} Vị trí cần kiểm tra: {errorField}.
            </p>
          )}
          {notice && <p role="status">{notice}</p>}
          <div className="lab-actions">
            <button type="button" disabled={busy} onClick={() => onRun(save)}>
              Lưu nháp
            </button>
            {step > 0 && (
              <button type="button" disabled={busy} onClick={() => setStep(step - 1)}>
                Quay lại
              </button>
            )}
            <button className="classroom-primary ts-button" disabled={busy} type="submit">
              {busy ? 'Đang xử lý…' : step === 3 ? 'Giao Lab' : 'Tiếp tục'}
            </button>
          </div>
        </fieldset>
      </form>
    </section>
  );
}

function SubtaskWeights({ api, item, busy, onRun, onChange, namePrefix }) {
  return (
    <fieldset name={`${namePrefix}.weights`} tabIndex={-1}>
      <legend>Điểm các nhóm test</legend>
      <button
        type="button"
        disabled={busy}
        onClick={() =>
          onRun(async (signal) => {
            const { data } = await api.metadata(item.problemVersionId, signal);
            onChange(
              data.groupKeys.map((groupKey) => ({
                groupKey,
                weight: item.weights?.find((w) => w.groupKey === groupKey)?.weight || '',
              })),
            );
          })
        }
      >
        Tải nhóm từ đề
      </button>
      {item.weights?.map((w, i) => (
        <label key={w.groupKey}>
          Nhóm {w.groupKey}
          <input
            inputMode="decimal"
            name={`${namePrefix}.weights[${i}].weight`}
            autoComplete="off"
            required
            value={w.weight}
            onChange={(e) =>
              onChange(
                item.weights.map((v, index) =>
                  index === i ? { ...v, weight: e.target.value } : v,
                ),
              )
            }
          />
        </label>
      ))}
      <p className="lab-help">
        Điểm các nhóm phải bằng điểm bài. Không sửa thành phần test của nhóm tại đây.
      </p>
    </fieldset>
  );
}

export { instant, local };
