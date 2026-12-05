import { RefreshCw } from 'lucide-react'

import { formatTime } from '../../utils/format.js'

export default function Header({ title, detail, refreshedAt, refreshing, onRefresh }) {
  return (
    <header className="mb-6 flex flex-wrap items-start justify-between gap-4">
      <div>
        <h1 className="text-xl font-semibold tracking-tight">{title}</h1>
        {detail ? <p className="mt-1 max-w-3xl text-sm text-muted">{detail}</p> : null}
      </div>
      {onRefresh ? (
        <div className="flex items-center gap-3">
          <p className="text-xs text-muted">
            {refreshedAt ? `Updated ${formatTime(refreshedAt)}` : 'Not updated yet'}
          </p>
          <button
            type="button"
            onClick={onRefresh}
            className="inline-flex items-center gap-2 rounded-md border border-line bg-panel px-3 py-1.5 text-sm hover:bg-panel-2"
          >
            <RefreshCw size={14} className={refreshing ? 'animate-spin' : ''} aria-hidden="true" />
            Refresh
          </button>
        </div>
      ) : null}
    </header>
  )
}
