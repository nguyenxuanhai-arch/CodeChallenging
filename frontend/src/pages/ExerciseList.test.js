import { fireEvent, render, screen } from '@testing-library/react';
import ExerciseList from './ExerciseList';

test('filters the sample list and restores it when the query is cleared', () => {
  render(<ExerciseList />);
  const input = screen.getByPlaceholderText('Tìm bài tập, chủ đề...');
  expect(screen.getByText('2. Add Two Numbers')).toBeInTheDocument();
  fireEvent.change(input, { target: { value: 'two sum' } });
  expect(screen.getByText('1. Two Sum')).toBeInTheDocument();
  expect(screen.queryByText('2. Add Two Numbers')).not.toBeInTheDocument();
  fireEvent.change(input, { target: { value: '' } });
  expect(screen.getByText('2. Add Two Numbers')).toBeInTheDocument();
});
