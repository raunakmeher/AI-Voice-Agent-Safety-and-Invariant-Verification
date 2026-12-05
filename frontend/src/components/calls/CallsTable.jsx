import { Link } from 'react-router-dom'

import { formatTime, shortId } from '../../utils/format.js'
import StatusBadge from '../common/StatusBadge.jsx'

export default function CallsTable({ run }) {
  return (
    <div className="overflow-x-auto rounded-md border border-line">
      <table className="min-w-full text-left text-sm">
        <thead className="bg-panel-2 text-xs uppercase tracking-wide text-muted">
          <tr>
            <th className="px-3 py-2 font-medium">Call</th>
            <th className="px-3 py-2 font-medium">Verification</th>
            <th className="px-3 py-2 font-medium">Timeline</th>
            <th className="px-3 py-2 font-medium">Verified</th>
            <th className="px-3 py-2 font-medium">Results</th>
          </tr>
        </thead>
        <tbody>
          <tr>
            <td className="px-3 py-2">
              <Link className="font-mono text-info hover:underline" to={`/calls/${run.callId}`} title={run.callId}>
                {shortId(run.callId)}
              </Link>
            </td>
            <td className="px-3 py-2"><StatusBadge value={run.auditStatus} /></td>
            <td className="px-3 py-2 text-muted">{run.timelineComplete ? 'Complete' : 'Incomplete'}</td>
            <td className="px-3 py-2 text-muted">{formatTime(run.completedAt)}</td>
            <td className="px-3 py-2 font-mono text-xs">
              {run.failCount} fail · {run.warnCount} warn · {run.passCount} pass
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  )
}
