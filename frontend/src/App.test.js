import { render, screen, within } from '@testing-library/react';
import App from './App';

test('renders the Vietnamese home page and practice route', () => {
  render(<App />);
  expect(screen.getByRole('heading', { level: 1, name: 'Nền tảng luyện lập trình cho người Việt' })).toBeInTheDocument();
  const navigation = within(screen.getByRole('navigation'));
  expect(navigation.getByRole('link', { name: 'Luyện tập' })).toHaveAttribute('href', '/practice');
});
