import { Link } from 'react-router-dom'

import { formatTime, shortId } from '../../utils/format.js'
import { isViolation } from '../../utils/status.js'
import StatusBadge from '../common/StatusBadge.jsx'

export default function RecentCallsTable({ runs }) {
  return (
    <div className="overflow-x-auto rounded-md border border-line">
      <table className="min-w-full text-left text-sm">
        <thead className="bg-panel-2 text-xs uppercase tracking-wide text-muted">
          <tr>
            <th className="px-3 py-2 font-medium">Call</th>
            <th className="px-3 py-2 font-medium">Status</th>
            <th className="px-3 py-2 font-medium">Critical / high</th>
            <th className="px-3 py-2 font-medium">Verified</th>
            <th className="px-3 py-2 font-medium">Action</th>
          </tr>
        </thead>
        <tbody>
          {runs.map((run) => (
            <tr key={run.callId} className="border-t border-line">
              <td className="px-3 py-2 font-mono" title={run.callId}>{shortId(run.callId)}</td>
              <td className="px-3 py-2"><StatusBadge value={run.auditStatus} /></td>
              <td className="px-3 py-2 font-mono">{criticalHigh(run)}</td>
              <td className="px-3 py-2 text-muted">{formatTime(run.completedAt)}</td>
              <td className="px-3 py-2">
                <Link className="text-info hover:underline" to={`/calls/${run.callId}`}>Open audit</Link>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

function criticalHigh(run) {
  return (run.results ?? []).filter((result) =>
    isViolation(result) && (result.severity === 'CRITICAL' || result.severity === 'HIGH')).length
}
