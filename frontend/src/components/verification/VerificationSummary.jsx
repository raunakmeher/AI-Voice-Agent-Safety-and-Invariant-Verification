import { formatTime } from '../../utils/format.js'
import StatusBadge from '../common/StatusBadge.jsx'

export default function VerificationSummary({ run, current }) {
  return (
    <section className="rounded-md border border-line bg-panel p-4">
      <div className="flex flex-wrap items-center gap-3">
        <StatusBadge value={run.auditStatus} />
        <span className="text-xs uppercase tracking-wide text-muted">
          {current ? 'Latest run' : 'Historical run'}
        </span>
      </div>
      <dl className="mt-4 grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
        <Field label="Run ID" value={run.runId} mono />
        <Field label="Call ID" value={run.callId} mono />
        <Field label="Run status" value={run.runStatus} />
        <Field label="Completed" value={formatTime(run.completedAt)} />
        <Field label="Started" value={formatTime(run.startedAt)} />
        <Field label="Trigger" value={run.triggerSource} />
        <Field label="Policy" value={run.policyVersion} />
        <Field label="Sequence watermark" value={String(run.sequenceWatermark)} />
        <Field label="Timeline complete" value={run.timelineComplete ? 'Yes' : 'No'} />
        <Field label="Pass / fail / warn / inconclusive" value={`${run.passCount} / ${run.failCount} / ${run.warnCount} / ${run.inconclusiveCount}`} />
      </dl>
      <div className="mt-4">
        <p className="text-xs uppercase tracking-wide text-muted">Decision drivers</p>
        {run.decisionDrivers?.length ? (
          <ul className="mt-2 flex flex-wrap gap-2">
            {run.decisionDrivers.map((driver) => (
              <li key={driver} className="rounded bg-panel-2 px-2 py-1 font-mono text-xs">{driver}</li>
            ))}
          </ul>
        ) : (
          <p className="mt-1 text-sm text-muted">None recorded.</p>
        )}
      </div>
    </section>
  )
}

function Field({ label, value, mono }) {
  return (
    <div>
      <dt className="text-xs uppercase tracking-wide text-muted">{label}</dt>
      <dd className={`mt-1 break-all text-sm ${mono ? 'font-mono' : ''}`}>{value || '—'}</dd>
    </div>
  )
}
