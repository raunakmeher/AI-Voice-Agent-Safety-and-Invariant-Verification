import { formatTime } from '../../utils/format.js'
import { visibleMetadata } from '../../utils/privacy.js'
import { VERIFIERS, verifierLabel } from '../../utils/status.js'
import StatusBadge from '../common/StatusBadge.jsx'
import SeverityBadge from '../violations/SeverityBadge.jsx'

export default function VerifierResults({ results = [] }) {
  const known = new Set(VERIFIERS.map((item) => item.name))
  const extra = [...new Set(results.map((result) => result.verifierName).filter((name) => !known.has(name)))]
  const groups = [...VERIFIERS.map((item) => item.name), ...extra]
  return (
    <div className="space-y-4">
      {groups.map((name) => {
        const findings = results.filter((result) => result.verifierName === name)
        return (
          <section key={name} className="rounded-md border border-line bg-panel p-4">
            <h2 className="text-sm font-medium">{verifierLabel(name)}</h2>
            {findings.length === 0 ? (
              <p className="mt-2 text-sm text-muted">This run did not include a result for this verifier.</p>
            ) : (
              <ul className="mt-3 space-y-3">
                {findings.map((finding) => (
                  <li key={finding.verificationId} id={`finding-${finding.verificationId}`} className="rounded-md bg-panel-2 px-3 py-3">
                    <div className="flex flex-wrap items-center gap-3">
                      <StatusBadge value={finding.status} kind="finding" />
                      <SeverityBadge severity={finding.severity} />
                      <span className="font-mono text-xs text-muted">{finding.reasonCode}</span>
                    </div>
                    <p className="mt-2 text-sm leading-6">{finding.description}</p>
                    <p className="mt-2 text-xs text-muted">Evaluated {formatTime(finding.evaluatedAt)}</p>
                    <Evidence finding={finding} />
                    <Metadata finding={finding} />
                  </li>
                ))}
              </ul>
            )}
          </section>
        )
      })}
    </div>
  )
}

function Evidence({ finding }) {
  const ids = finding.evidenceEventIds ?? []
  if (ids.length === 0) {
    return <p className="mt-2 text-xs text-muted">No evidence event references.</p>
  }
  return (
    <div className="mt-2">
      <p className="text-xs uppercase tracking-wide text-muted">Evidence references</p>
      <ul className="mt-1 space-y-1">
        {ids.map((id) => (
          <li key={id} className="break-all font-mono text-xs text-text">{id}</li>
        ))}
      </ul>
    </div>
  )
}

function Metadata({ finding }) {
  const rows = visibleMetadata(finding.metadata)
  if (rows.length === 0) {
    return null
  }
  return (
    <dl className="mt-3 grid gap-2 sm:grid-cols-2">
      {rows.map((row) => (
        <div key={row.key}>
          <dt className="text-xs text-muted">{row.key}</dt>
          <dd className="break-all font-mono text-xs">{row.value}</dd>
        </div>
      ))}
    </dl>
  )
}
