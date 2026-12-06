import { Route, Routes } from 'react-router-dom'

import DashboardLayout from './components/layout/DashboardLayout.jsx'
import CallDetailsPage from './pages/CallDetailsPage.jsx'
import CallsPage from './pages/CallsPage.jsx'
import DashboardPage from './pages/DashboardPage.jsx'
import SystemHealthPage from './pages/SystemHealthPage.jsx'
import VerificationPage from './pages/VerificationPage.jsx'
import ViolationsPage from './pages/ViolationsPage.jsx'
import RecordingsPage from './pages/RecordingsPage.jsx'

export default function App() {
  return (
    <Routes>
      <Route element={<DashboardLayout />}>
        <Route index element={<DashboardPage />} />
        <Route path="calls" element={<CallsPage />} />
        <Route path="calls/:callId" element={<CallDetailsPage />} />
        <Route path="calls/:callId/runs/:runId" element={<CallDetailsPage />} />
        <Route path="violations" element={<ViolationsPage />} />
        <Route path="verification" element={<VerificationPage />} />
        <Route path="health" element={<SystemHealthPage />} />
        <Route path="recordings" element={<RecordingsPage />} />
      </Route>
    </Routes>
  )
}
