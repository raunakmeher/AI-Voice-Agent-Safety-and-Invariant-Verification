import { Link } from 'react-router-dom'

import { shortId } from '../../utils/format.js'
import { verifierLabel } from '../../utils/status.js'
import StatusBadge from '../common/StatusBadge.jsx'
import SeverityBadge from './SeverityBadge.jsx'

export default function ViolationsTable({ findings, callId }) {
  return (
    <div className="overflow-x-auto rounded-md border border-line">
      <table className="min-w-full text-left text-sm">
        <thead className="bg-panel-2 text-xs uppercase tracking-wide text-muted">
          <tr>
            <th className="px-3 py-2 font-medium">Call</th>
            <th className="px-3 py-2 font-medium">Verifier</th>
            <th className="px-3 py-2 font-medium">Status</th>
            <th className="px-3 py-2 font-medium">Severity</th>
            <th className="px-3 py-2 font-medium">Code</th>
            <th className="px-3 py-2 font-medium">Finding</th>
          </tr>
        </thead>
        <tbody>
          {findings.map((finding) => (
            <tr key={finding.verificationId} className="border-t border-line">
              <td className="px-3 py-2">
                <Link className="font-mono text-info hover:underline" to={`/calls/${callId}#finding-${finding.verificationId}`}>
                  {shortId(callId)}
                </Link>
              </td>
              <td className="px-3 py-2">{verifierLabel(finding.verifierName)}</td>
              <td className="px-3 py-2"><StatusBadge value={finding.status} kind="finding" /></td>
              <td className="px-3 py-2"><SeverityBadge severity={finding.severity} /></td>
              <td className="px-3 py-2 font-mono text-xs">{finding.reasonCode}</td>
              <td className="max-w-md px-3 py-2 text-muted">{finding.description}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}
