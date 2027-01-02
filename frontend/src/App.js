import { BrowserRouter, Route, Routes } from 'react-router-dom';
import ExerciseList from './pages/ExerciseList';
import LearningPreviewLayout from './layouts/LearningPreviewLayout';
import PracticePreviewPage from './pages/PracticePreviewPage';
import ClassesPreviewPage from './pages/ClassesPreviewPage';
import ClassroomPage from './pages/ClassroomPage';
import AccountPage from './pages/AccountPage';
import LabPage from './pages/LabPage';
import { AuthProvider } from './features/auth';

export default function App() {
  return (
    <AuthProvider>
      <BrowserRouter>
        <Routes>
          <Route path="/auth" element={<AccountPage />} />
          <Route path="/preview/cc-58" element={<LearningPreviewLayout />}>
            <Route index element={<PracticePreviewPage />} />
            <Route path="classes" element={<ClassesPreviewPage />} />
          </Route>
          <Route path="/" element={<ExerciseList />} />
          <Route path="/classes" element={<ClassroomPage />} />
          <Route path="/classes/:classId/labs" element={<LabPage />} />
          <Route path="/practice" element={<ExerciseList />} />
        </Routes>
      </BrowserRouter>
    </AuthProvider>
  );
}
