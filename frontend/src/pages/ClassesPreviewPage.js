import { useState } from 'react';
import { useOutletContext } from 'react-router-dom';
import ClassPreview from '../features/classes/components/ClassPreview';

export default function ClassesPreviewPage() {
  const openDetail = useOutletContext();
  const [currentClass, setCurrentClass] = useState('java');

  return (
    <ClassPreview
      currentClass={currentClass}
      onClassChange={setCurrentClass}
      openDetail={openDetail}
    />
  );
}
