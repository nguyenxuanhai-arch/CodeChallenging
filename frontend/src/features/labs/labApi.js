const id = (v) => typeof v === 'string' && /^[A-Za-z0-9_-]{1,96}$/.test(v);
const date = (v) => typeof v === 'string' && Number.isFinite(Date.parse(v));
const score = (v) => typeof v === 'string' && /^\d+(\.\d+)?$/.test(v);
const zone = (v) => {
  if (typeof v !== 'string') return false;
  try {
    new Intl.DateTimeFormat('vi-VN', { timeZone: v });
    return true;
  } catch {
    return false;
  }
};
const policySchema = (v) =>
  v &&
  ['OFF', 'LIMITED', 'EXTENDED'].includes(v.preset) &&
  Array.isArray(v.allowedFunctions) &&
  v.allowedFunctions.every((code) => ['AI-01', 'AI-02', 'AI-03', 'AI-04'].includes(code)) &&
  Number.isInteger(v.maxHintLevel) &&
  v.maxHintLevel >= 0 &&
  v.maxHintLevel <= 3;
const editableItem = (v) =>
  v &&
  id(v.problemVersionId) &&
  ['ALL_OR_NOTHING', 'PARTIAL', 'SUBTASK'].includes(v.mode) &&
  typeof v.maxScore === 'string' &&
  Array.isArray(v.languages) &&
  v.languages.every((l) => ['C', 'CPP', 'JAVA', 'PYTHON'].includes(l)) &&
  policySchema(v.aiPolicy) &&
  (v.weights == null ||
    (Array.isArray(v.weights) &&
      v.weights.every((w) => w && typeof w.groupKey === 'string' && typeof w.weight === 'string')));
export const labSchema = (v) =>
  v &&
  id(v.labId) &&
  id(v.classId) &&
  typeof v.title === 'string' &&
  Number.isInteger(v.revision) &&
  zone(v.timeZone) &&
  date(v.opensAt) &&
  date(v.deadlineAt) &&
  score(v.maxScore) &&
  Array.isArray(v.items) &&
  v.items.length > 0 &&
  v.items.every(
    (item) =>
      item &&
      id(item.labItemId) &&
      id(item.setup?.problemId) &&
      id(item.setup?.problemVersionId) &&
      score(item.setup.maxScore) &&
      ['ALL_OR_NOTHING', 'PARTIAL', 'SUBTASK'].includes(item.setup.mode) &&
      Array.isArray(item.setup.languages) &&
      item.setup.languages.length > 0 &&
      id(item.setup.aiPolicy?.aiPolicyVersionId) &&
      policySchema(item.setup.aiPolicy.policy),
  );
const draftSchema = (v) =>
  v &&
  id(v.draftId) &&
  Number.isInteger(v.revision) &&
  v.input &&
  typeof v.input === 'object' &&
  !Array.isArray(v.input) &&
  (v.input.title == null || typeof v.input.title === 'string') &&
  (v.input.timeZone == null || zone(v.input.timeZone)) &&
  (v.input.opensAt == null || date(v.input.opensAt)) &&
  (v.input.deadlineAt == null || date(v.input.deadlineAt)) &&
  (v.input.maxScore == null || typeof v.input.maxScore === 'string') &&
  (v.input.audienceMembershipIds == null ||
    (Array.isArray(v.input.audienceMembershipIds) && v.input.audienceMembershipIds.every(id))) &&
  (v.input.items == null || (Array.isArray(v.input.items) && v.input.items.every(editableItem)));
const page = (check) => (v) =>
  v &&
  Array.isArray(v.items) &&
  v.items.every(check) &&
  (v.nextCursor === null || typeof v.nextCursor === 'string');
const metadataSchema = (v) =>
  v &&
  id(v.problemId) &&
  id(v.problemVersionId) &&
  typeof v.title === 'string' &&
  Array.isArray(v.languages) &&
  v.languages.length > 0 &&
  Array.isArray(v.eligibleModes) &&
  v.languages.every((language) => ['C', 'CPP', 'JAVA', 'PYTHON'].includes(language)) &&
  v.eligibleModes.every((mode) => ['ALL_OR_NOTHING', 'PARTIAL', 'SUBTASK'].includes(mode)) &&
  Array.isArray(v.groupKeys) &&
  v.groupKeys.every((key) => typeof key === 'string' && key.length > 0 && key.length <= 96);

export function createLabApi(client, classId) {
  const root = '/api/v1/classes/' + encodeURIComponent(classId);
  const keys = new Map();
  async function request(path, { method = 'GET', body, etag, signal, check } = {}) {
    const headers = {};
    if (etag) headers['If-Match'] = etag;
    if (method === 'POST') {
      const fingerprint = JSON.stringify([path, body, etag]);
      if (!keys.has(fingerprint)) keys.set(fingerprint, window.crypto.randomUUID());
      headers['Idempotency-Key'] = keys.get(fingerprint);
    }
    const response = await client.request(path, { method, body, headers, signal });
    const data = await response.json();
    if (signal?.aborted) throw new DOMException('Yêu cầu đã hủy', 'AbortError');
    if (check && !check(data))
      throw new Error('Dữ liệu Lab chưa đúng định dạng. Vui lòng tải lại.');
    return { data, etag: response.headers.get('ETag') };
  }
  const query = (cursor) => (cursor ? '?cursor=' + encodeURIComponent(cursor) : '');
  return {
    problems: (cursor, signal) =>
      request('/api/v1/problems' + query(cursor), {
        signal,
        check: page(
          (v) => v && id(v.problemId) && id(v.problemVersionId) && typeof v.title === 'string',
        ),
      }),
    labs: (cursor, signal) =>
      request(root + '/labs' + query(cursor), { signal, check: page(labSchema) }),
    drafts: (cursor, signal) =>
      request(root + '/lab-drafts' + query(cursor), { signal, check: page(draftSchema) }),
    members: (cursor, signal) =>
      request(root + '/memberships' + query(cursor), {
        signal,
        check: page((v) => v && id(v.membershipId) && id(v.userId)),
      }),
    metadata: (version, signal) =>
      request(root + '/lab-problem-versions/' + encodeURIComponent(version), {
        signal,
        check: metadataSchema,
      }),
    save: (draft, input, signal) =>
      request(root + '/lab-drafts' + (draft ? '/' + draft.data.draftId : ''), {
        method: draft ? 'PUT' : 'POST',
        body: { ...input, opensAt: input.opensAt || null, deadlineAt: input.deadlineAt || null },
        etag: draft?.etag,
        signal,
        check: draftSchema,
      }),
    publish: (draft, signal) =>
      request(root + '/lab-drafts/' + draft.data.draftId + '/publications', {
        method: 'POST',
        etag: draft.etag,
        signal,
        check: labSchema,
      }),
    extend: (lab, deadlineAt, reason, signal) =>
      request(root + '/labs/' + lab.labId + '/deadline-versions', {
        method: 'POST',
        body: { deadlineAt, reason },
        etag: '"' + lab.revision + '"',
        signal,
        check: (v) =>
          v && id(v.deadlineVersionId) && date(v.deadlineAt) && Number.isInteger(v.versionNo),
      }),
    restore: (labId, membershipId, reason, signal) =>
      request(root + '/lab-access-restorations', {
        method: 'POST',
        body: { labId, membershipId, reason },
        signal,
        check: (v) => v && id(v.assignmentRevisionId),
      }),
  };
}
