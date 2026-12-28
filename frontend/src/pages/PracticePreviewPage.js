import { useOutletContext, useSearchParams } from 'react-router-dom';
import PracticePreview from '../features/practice/components/PracticePreview';

const filterKeys = ['q', 'difficulty', 'topic', 'progress'];

export default function PracticePreviewPage() {
  const openDetail = useOutletContext();
  const [searchParams, setSearchParams] = useSearchParams();
  const filters = Object.fromEntries(filterKeys.map((key) => [key, searchParams.get(key) ?? '']));

  function updateFilters(patch) {
    const next = new URLSearchParams(searchParams);
    for (const key of filterKeys) {
      if (!Object.hasOwn(patch, key)) continue;
      if (patch[key]) next.set(key, patch[key]);
      else next.delete(key);
    }
    setSearchParams(next, { replace: true });
  }

  return (
    <PracticePreview filters={filters} onFiltersChange={updateFilters} openDetail={openDetail} />
  );
}
