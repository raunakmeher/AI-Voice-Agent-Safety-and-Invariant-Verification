import { Activity, ClipboardList, LayoutDashboard, Phone, ShieldAlert, Stethoscope, AudioLines } from 'lucide-react'
import { NavLink } from 'react-router-dom'

const links = [
  { to: '/', label: 'Overview', icon: LayoutDashboard, end: true },
  { to: '/calls', label: 'Calls', icon: Phone },
  { to: '/recordings', label: 'Recordings', icon: AudioLines },
  { to: '/violations', label: 'Findings', icon: ShieldAlert },
  { to: '/verification', label: 'Verification', icon: ClipboardList },
  { to: '/health', label: 'System', icon: Activity },
]

export default function Sidebar() {
  return (
    <aside className="border-b border-line bg-panel lg:min-h-screen lg:w-60 lg:border-b-0 lg:border-r">
      <div className="flex items-center gap-3 px-4 py-4">
        <span className="flex h-9 w-9 items-center justify-center rounded-md bg-panel-2 text-info">
          <Stethoscope size={18} aria-hidden="true" />
        </span>
        <div>
          <p className="text-sm font-semibold tracking-wide">Vigilant</p>
          <p className="text-xs text-muted">Compliance monitor</p>
        </div>
      </div>
      <nav className="flex gap-1 overflow-x-auto px-2 pb-3 lg:block lg:px-2" aria-label="Primary">
        {links.map((link) => (
          <NavLink
            key={link.to}
            to={link.to}
            end={link.end}
            className={({ isActive }) =>
              `flex items-center gap-2 whitespace-nowrap rounded-md px-3 py-2 text-sm ${
                isActive ? 'bg-panel-2 text-text' : 'text-muted hover:bg-panel-2 hover:text-text'
              }`
            }
          >
            <link.icon size={16} aria-hidden="true" />
            {link.label}
          </NavLink>
        ))}
      </nav>
      <p className="hidden px-4 py-4 text-xs leading-5 text-muted lg:block">
        Inspection only. This dashboard is not authenticated and does not decide compliance.
      </p>
    </aside>
  )
}
