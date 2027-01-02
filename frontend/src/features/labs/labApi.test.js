import { createLabApi, labSchema } from './labApi';

const reply = (body) => ({ json: async () => body, headers: { get: () => '"1"' } });
beforeEach(() => {
  Object.defineProperty(window, 'crypto', {
    configurable: true,
    value: { randomUUID: jest.fn(() => 'fixture-operation-key') },
  });
});

test('gửi lại yêu cầu tạo nháp sau mất phản hồi giữ nguyên khóa', async () => {
  const client = {
    request: jest
      .fn()
      .mockRejectedValueOnce(new TypeError('Mất phản hồi'))
      .mockResolvedValue(reply({ draftId: 'draft-a', revision: 1, input: { title: 'Lab' } })),
  };
  const api = createLabApi(client, 'class-a');
  await expect(api.save(null, { title: 'Lab' })).rejects.toThrow('Mất phản hồi');
  await api.save(null, { title: 'Lab' });
  expect(client.request.mock.calls[0][1].headers['Idempotency-Key']).toBe(
    client.request.mock.calls[1][1].headers['Idempotency-Key'],
  );
});

test('lưu nháp hiện có gửi đúng revision và không giả tạo dữ liệu khi response sai', async () => {
  const client = {
    request: jest
      .fn()
      .mockResolvedValue(reply({ draftId: 'draft-a', revision: 2, input: { title: 'Mới' } })),
  };
  const api = createLabApi(client, 'class-a');
  await api.save({ data: { draftId: 'draft-a' }, etag: '"1"' }, { title: 'Mới' });
  expect(client.request).toHaveBeenCalledWith(
    '/api/v1/classes/class-a/lab-drafts/draft-a',
    expect.objectContaining({ method: 'PUT', headers: { 'If-Match': '"1"' } }),
  );
  client.request.mockResolvedValue(
    reply({ items: [{ labId: 'missing-configuration' }], nextCursor: null }),
  );
  await expect(api.labs()).rejects.toThrow('chưa đúng định dạng');
  expect(labSchema({ labId: 'fake', items: [] })).toBeFalsy();
  client.request.mockResolvedValue(reply({ items: [null], nextCursor: null }));
  await expect(api.labs()).rejects.toThrow('chưa đúng định dạng');
});

test('yêu cầu bị hủy không trả dữ liệu từ phiên cũ', async () => {
  const abort = new AbortController();
  const client = {
    request: jest.fn(async () => {
      abort.abort();
      return reply({ items: [], nextCursor: null });
    }),
  };
  await expect(createLabApi(client, 'class-a').labs(null, abort.signal)).rejects.toHaveProperty(
    'name',
    'AbortError',
  );
});

test('nháp có item hỏng bị chặn ở biên HTTP trước khi render form', async () => {
  const client = {
    request: jest.fn(async () =>
      reply({
        items: [{ draftId: 'draft-a', revision: 1, input: { items: [null] } }],
        nextCursor: null,
      }),
    ),
  };
  await expect(createLabApi(client, 'class-a').drafts()).rejects.toThrow('chưa đúng định dạng');
});
