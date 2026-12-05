import { Link } from 'react-router-dom'

import { formatTime, shortId } from '../../utils/format.js'
import StatusBadge from '../common/StatusBadge.jsx'

export default function VerificationHistory({ history, callId, activeRunId, emptyDetail }) {
  const runs = history?.runs ?? []
  const page = history?.page ?? 0
  const size = history?.size ?? runs.length
  const total = history?.total ?? runs.length
  const pages = Math.max(1, Math.ceil(total / size))
  return (
    <section className="rounded-md border border-line bg-panel p-4">
      <div className="flex items-baseline justify-between gap-3">
        <h2 className="text-sm font-medium">Verification history</h2>
        <p className="text-xs text-muted">{total} run{total === 1 ? '' : 's'}</p>
      </div>
      {runs.length === 0 ? (
        <p className="mt-3 text-sm text-muted">{emptyDetail || 'No runs on this page.'}</p>
      ) : (
        <div className="mt-3 overflow-x-auto">
          <table className="min-w-full text-left text-sm">
            <thead className="text-xs uppercase tracking-wide text-muted">
              <tr>
                <th className="py-2 pr-3 font-medium">Run</th>
                <th className="py-2 pr-3 font-medium">Status</th>
                <th className="py-2 pr-3 font-medium">Trigger</th>
                <th className="py-2 pr-3 font-medium">Completed</th>
                <th className="py-2 font-medium">Results</th>
              </tr>
            </thead>
            <tbody>
              {runs.map((run) => (
                <tr key={run.runId} className="border-t border-line">
                  <td className="py-2 pr-3">
                    <Link className="font-mono text-info hover:underline" to={`/calls/${callId}/runs/${run.runId}`} title={run.runId}>
                      {shortId(run.runId)}
                    </Link>
                    {run.runId === activeRunId ? <span className="ml-2 text-xs text-muted">open</span> : null}
                  </td>
                  <td className="py-2 pr-3"><StatusBadge value={run.auditStatus} /></td>
                  <td className="py-2 pr-3">{run.triggerSource}</td>
                  <td className="py-2 pr-3 text-muted">{formatTime(run.completedAt)}</td>
                  <td className="py-2 font-mono text-xs">
                    {run.passCount} pass · {run.failCount} fail · {run.warnCount} warn
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <div className="mt-3 flex items-center justify-between text-xs text-muted">
        <span>Page {page + 1} of {pages}</span>
        <span>The API pages history. It does not filter by status.</span>
      </div>
    </section>
  )
}
