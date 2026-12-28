export const topicLabels = {
  arrays: 'Mảng',
  math: 'Số học',
  search: 'Tìm kiếm',
  sorting: 'Sắp xếp',
  'dynamic-programming': 'Quy hoạch động',
};

const problemRows = [
  ['tong-day-so', 'Tính tổng dãy số', 'EASY', 'arrays'],
  ['so-nguyen-to', 'Kiểm tra số nguyên tố', 'EASY', 'math'],
  ['tim-kiem-nhi-phan', 'Tìm kiếm nhị phân', 'MEDIUM', 'search'],
  ['sap-xep-mang', 'Sắp xếp mảng tăng dần', 'MEDIUM', 'sorting'],
  ['day-con-lon-nhat', 'Dãy con có tổng lớn nhất', 'HARD', 'dynamic-programming'],
  ['dem-xuat-hien', 'Đếm số lần xuất hiện', 'EASY', 'arrays'],
  ['uoc-chung', 'Tìm ước chung lớn nhất', 'EASY', 'math'],
];

export const problemSummaries = problemRows.map(([problemId, title, difficulty, topicId]) => ({
  problemId,
  problemVersionId: problemId + '-v1',
  title,
  difficulty,
  topics: [topicId],
  tags: [],
}));

// Separate mock profile data. ProblemSummary carries no personal progress.
export const mockProgress = {
  'tong-day-so': 'solved',
  'so-nguyen-to': 'solved',
  'tim-kiem-nhi-phan': 'started',
};
