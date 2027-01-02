import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import LabWizard, { instant, local } from './LabWizard';

function setup(initial = null) {
  const api = {
    save: jest.fn(async (_, input) => ({
      data: { draftId: 'draft-a', revision: 1, input },
      etag: '"1"',
    })),
    metadata: jest.fn(async () => ({
      data: {
        title: 'Tổng hai số',
        problemVersionId: 'version-a',
        languages: ['C'],
        groupKeys: ['basic'],
      },
    })),
    publish: jest.fn(async () => ({ data: { labId: 'lab-a', title: 'Lab đã giao' } })),
  };
  const onAssigned = jest.fn();
  render(
    <LabWizard
      api={api}
      initial={initial}
      members={[{ membershipId: 'm-a', userId: 'Sinh viên giả', role: 'STUDENT', state: 'ACTIVE' }]}
      busy={false}
      onRun={(action) => action(new AbortController().signal)}
      onClose={jest.fn()}
      onAssigned={onAssigned}
    />,
  );
  return { api, onAssigned };
}

test('giữ nội dung khi quay lại bước và lưu nháp trên máy chủ', async () => {
  const { api } = setup();
  userEvent.type(screen.getByLabelText('Tên Lab'), 'Lab thử');
  userEvent.click(screen.getByRole('button', { name: 'Chấm và AI' }));
  userEvent.click(screen.getByRole('button', { name: 'Quay lại' }));
  expect(screen.getByLabelText('Tên Lab')).toHaveValue('Lab thử');
  userEvent.click(screen.getByLabelText('Sinh viên giả'));
  userEvent.click(screen.getByRole('button', { name: 'Lưu nháp' }));
  await screen.findByText('Đã lưu nháp trên máy chủ.');
  expect(api.save.mock.calls[0][1]).toEqual(
    expect.objectContaining({ title: 'Lab thử', audienceMembershipIds: ['m-a'] }),
  );
});

test('thêm bài bằng metadata và tắt AI không giữ chức năng hoặc trần cũ', async () => {
  const { api } = setup();
  userEvent.type(screen.getByLabelText('Mã phiên bản đề'), 'version-a');
  userEvent.click(screen.getByRole('button', { name: 'Kiểm tra và thêm bài' }));
  await screen.findByText(/Đã thêm Tổng hai số/);
  userEvent.click(screen.getByRole('button', { name: 'Chấm và AI' }));
  userEvent.selectOptions(screen.getByLabelText('Chính sách AI'), 'OFF');
  expect(screen.getByLabelText('AI-02')).not.toBeChecked();
  expect(screen.getByLabelText('Trần gợi ý')).toBeDisabled();
  userEvent.click(screen.getByRole('button', { name: 'Lưu nháp' }));
  await waitFor(() => expect(api.save).toHaveBeenCalled());
  expect(api.save.mock.calls[0][1].items[0].aiPolicy).toEqual(
    expect.objectContaining({ preset: 'OFF', allowedFunctions: [], maxHintLevel: 0 }),
  );
});

test('ngày giờ Lab không phụ thuộc múi giờ thiết bị', () => {
  expect(instant('2027-01-02T08:30', 'Asia/Ho_Chi_Minh')).toBe('2027-01-02T01:30:00.000Z');
  expect(local('2027-01-02T01:30:00Z', 'Asia/Ho_Chi_Minh')).toBe('2027-01-02T08:30');
  expect(instant('2027-01-02T08:30', 'UTC')).toBe('2027-01-02T08:30:00.000Z');
});
