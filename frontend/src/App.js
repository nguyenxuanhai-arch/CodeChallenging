import React from 'react';
import { BrowserRouter, Routes, Route } from 'react-router-dom';
import PublicLayout from './layouts/PublicLayout';
import AdminLayout from './layouts/AdminLayout';
import HomePage from './pages/HomePage';
import ExerciseList from './pages/ExerciseList';
import PracticeWorkspace from './pages/PracticeWorkspace';
import AdminDashboard from './pages/AdminDashboard';
import LearningPreviewLayout from './layouts/LearningPreviewLayout';
import PracticePreviewPage from './pages/PracticePreviewPage';
import ClassesPreviewPage from './pages/ClassesPreviewPage';

function App() {
  return (
    <BrowserRouter>
      <Routes>
        <Route path="/preview/cc-58" element={<LearningPreviewLayout />}>
          <Route index element={<PracticePreviewPage />} />
          <Route path="classes" element={<ClassesPreviewPage />} />
        </Route>
        {/* Public Routes */}
        <Route element={<PublicLayout />}>
          <Route path="/" element={<HomePage />} />
          <Route path="/practice" element={<ExerciseList />} />
          <Route path="/practice/:problemId" element={<PracticeWorkspace />} />
        </Route>

        {/* Admin Routes */}
        <Route path="/admin" element={<AdminLayout />}>
          <Route index element={<AdminDashboard />} />
          <Route path="problems" element={<ExerciseList />} />
        </Route>
      </Routes>
    </BrowserRouter>
  );
}

export default App;
