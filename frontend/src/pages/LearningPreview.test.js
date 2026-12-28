import { useState } from 'react';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import PracticePreview from '../features/practice/components/PracticePreview';
import ClassPreview from '../features/classes/components/ClassPreview';

function openPreview() {
  function PracticeHarness() {
    const [filters, setFilters] = useState({ q: '', difficulty: '', topic: '', progress: '' });
    return (
      <PracticePreview
        filters={filters}
        onFiltersChange={(patch) => setFilters((previous) => ({ ...previous, ...patch }))}
        openDetail={jest.fn()}
      />
    );
  }
  render(<PracticeHarness />);
  return userEvent;
}

test('filters by Vietnamese text without accents and clears empty results', async () => {
  const user = openPreview();
  const search = screen.getByRole('searchbox');
  await user.type(search, 'so nguyen to');
  expect(screen.getByRole('button', { name: 'Kiểm tra số nguyên tố' })).toBeVisible();
  expect(screen.queryByRole('button', { name: 'Tính tổng dãy số' })).not.toBeInTheDocument();
  await user.selectOptions(screen.getByRole('combobox', { name: 'Độ khó' }), 'HARD');
  expect(screen.getByText('Không tìm thấy bài phù hợp')).toBeVisible();
  await user.click(screen.getByRole('button', { name: 'Xóa bộ lọc' }));
  expect(search).toHaveValue('');
  expect(search).toHaveFocus();
  expect(screen.getByText('7 bài lập trình')).toBeVisible();
});

test('shows a loading message and retries an error without clearing the query', async () => {
  const user = openPreview();
  const search = screen.getByRole('searchbox');
  await user.type(search, 'mảng');
  const scenario = screen.getByRole('combobox', { name: 'Trạng thái demo' });
  await user.selectOptions(scenario, 'loading');
  expect(screen.getByRole('status')).toHaveTextContent('Đang tải danh sách bài');
  await user.selectOptions(scenario, 'error');
  expect(screen.getByRole('alert')).toBeVisible();
  await user.click(screen.getByRole('button', { name: 'Thử lại' }));
  expect(search).toHaveValue('mảng');
  expect(search).toHaveFocus();
  expect(screen.getByRole('button', { name: 'Sắp xếp mảng tăng dần' })).toBeVisible();
});

test('shows mock permissions for the selected class and limits teaching assistants to their group', async () => {
  const openDetail = jest.fn();
  function ClassHarness() {
    const [currentClass, setCurrentClass] = useState('java');
    return (
      <ClassPreview
        currentClass={currentClass}
        onClassChange={setCurrentClass}
        openDetail={openDetail}
      />
    );
  }
  render(<ClassHarness />);
  const user = userEvent;
  const picker = screen.getByRole('combobox', { name: 'Lớp hiện tại' });
  expect(screen.getByText('Sinh viên', { exact: true })).toBeVisible();
  expect(screen.queryByRole('button', { name: 'Tạo Lab' })).not.toBeInTheDocument();
  await user.selectOptions(picker, 'algorithms');
  expect(screen.getByRole('button', { name: 'Tạo Lab' })).toBeVisible();
  await user.selectOptions(picker, 'python');
  expect(screen.getByText('Trợ giảng', { exact: true })).toBeVisible();
  expect(screen.getByRole('heading', { name: 'Bài nộp của Nhóm 02' })).toBeVisible();
  expect(screen.queryByText('Tìm số dương nhỏ nhất')).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Tạo Lab' })).not.toBeInTheDocument();
  const opener = screen.getAllByRole('button', { name: 'Xem bài' })[0];
  await user.click(opener);
  expect(openDetail).toHaveBeenCalledWith('Tính tổng dãy số', expect.stringContaining('Nhóm 02'));
});

test('does not expose Lab actions when the class is outside the mock memberships', () => {
  render(<ClassPreview currentClass="unknown" onClassChange={jest.fn()} openDetail={jest.fn()} />);
  expect(screen.getByText(/Không có quyền xem lớp này/)).toBeVisible();
  expect(screen.queryByRole('button', { name: 'Tạo Lab' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Xem bài' })).not.toBeInTheDocument();
});
