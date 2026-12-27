export const classes = [
  { id: 'java', title: 'Java cơ bản', role: 'student' },
  {
    id: 'python',
    title: 'Python ứng dụng',
    role: 'assistant',
    groupId: 'python-group-02',
    groupLabel: 'Nhóm 02',
  },
  { id: 'algorithms', title: 'Cấu trúc dữ liệu', role: 'instructor' },
];

export const labs = {
  java: [
    { id: '03', title: 'Mảng một chiều', due: '30/12, 20:00', done: 2, total: 5 },
    { id: '02', title: 'Vòng lặp trong Java', due: '23/12, 20:00', done: 5, total: 5 },
    { id: '01', title: 'Nhập xuất và biến', due: '16/12, 20:00', done: 5, total: 5 },
  ],
  algorithms: [
    { id: '02', title: 'Tìm kiếm và sắp xếp', due: '30/12, 20:00', done: 18, total: 32 },
    { id: '01', title: 'Độ phức tạp thuật toán', due: '23/12, 20:00', done: 29, total: 32 },
  ],
};

export const submissions = [
  ['demo-01', 'python', 'python-group-02', 'An', 'Tính tổng dãy số', '29/12, 20:12', 'graded'],
  [
    'demo-02',
    'python',
    'python-group-02',
    'Bình',
    'Đếm số lần xuất hiện',
    '29/12, 20:36',
    'pending',
  ],
  ['demo-03', 'python', 'python-group-02', 'Hà', 'Sắp xếp mảng tăng dần', '29/12, 21:05', 'graded'],
  [
    'demo-04',
    'python',
    'python-group-01',
    'Huy',
    'Tìm số dương nhỏ nhất',
    '29/12, 21:15',
    'graded',
  ],
].map(([id, classId, groupId, learner, title, submittedAtLabel, status]) => ({
  id,
  classId,
  groupId,
  learner,
  title,
  submittedAtLabel,
  status,
}));
