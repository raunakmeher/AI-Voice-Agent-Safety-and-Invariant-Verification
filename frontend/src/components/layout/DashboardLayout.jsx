import { Outlet } from 'react-router-dom'

import Sidebar from './Sidebar.jsx'

export default function DashboardLayout() {
  return (
    <div className="min-h-screen lg:flex">
      <Sidebar />
      <main className="min-w-0 flex-1 px-4 py-5 sm:px-6 lg:px-8">
        <Outlet />
      </main>
    </div>
  )
}
