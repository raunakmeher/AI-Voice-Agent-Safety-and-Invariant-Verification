import { useMemo } from 'react'
import { useNavigate } from 'react-router-dom'

import { getLatestVerification } from '../api/verificationApi.js'
import CallLookup from '../components/calls/CallLookup.jsx'
import EmptyState from '../components/common/EmptyState.jsx'
import ErrorState from '../components/common/ErrorState.jsx'
import LoadingState from '../components/common/LoadingState.jsx'
import ComplianceChart from '../components/dashboard/ComplianceChart.jsx'
import MetricCard from '../components/dashboard/MetricCard.jsx'
import RecentCallsTable from '../components/dashboard/RecentCallsTable.jsx'
import SeverityChart from '../components/dashboard/SeverityChart.jsx'
import Header from '../components/layout/Header.jsx'
import { usePolling } from '../hooks/usePolling.js'
import { classifyLookupError } from '../utils/inspections.js'
import { shortId } from '../utils/format.js'
import { loadPlatformMetrics } from '../utils/operations.js'
import { readOpenedCallIds, rememberCallId } from '../utils/recentCalls.js'
import { isViolation } from '../utils/status.js'

const POLL_MS = 15000

export default function DashboardPage() {
  const navigate = useNavigate()
  const monitor = usePolling(loadDashboard, POLL_MS)
  const data = monitor.data
  const session = data?.inspections ?? []
  const counts = useMemo(() => countAudits(session), [session])

  return (
    <div>
      <Header
        title="Overview"
        detail="Platform counters come from Actuator. Audit totals for every call are not available because the backend has no call or finding list."
        refreshedAt={monitor.refreshedAt}
        refreshing={monitor.status === 'refreshing'}
        onRefresh={monitor.refresh}
      />
      {monitor.status === 'loading' && !data ? <LoadingState label="Loading platform counters" /> : null}
      {monitor.status === 'error' && !data ? <ErrorState error={monitor.error} onRetry={monitor.refresh} /> : null}
      {data ? (
        <div className="space-y-6">
          {monitor.status === 'error' ? <ErrorState error={monitor.error} onRetry={monitor.refresh} /> : null}
          {data.lookupErrors.length > 0 ? (
            <div className="rounded-md border border-critical/40 bg-panel px-4 py-4" role="alert">
              <p className="text-sm font-medium text-critical">Some opened calls could not be loaded</p>
              <ul className="mt-2 space-y-1">
                {data.lookupErrors.map((item) => (
                  <li key={item.callId} className="text-sm text-text">
                    <span className="font-mono">{shortId(item.callId)}</span>
                    {item.status ? <span className="ml-2 font-mono text-xs text-muted">HTTP {item.status}</span> : null}
                    <span className="mt-0.5 block text-muted">{item.message}</span>
                  </li>
                ))}
              </ul>
            </div>
          ) : null}
          <section className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
            {data.metrics.cards.map((card) => (
              <MetricCard
                key={card.name}
                label={card.label}
                value={card.unavailable ? null : card.value}
                detail={card.unavailable ? 'Metric is not registered' : 'Actuator counter or gauge'}
              />
            ))}
          </section>
          <section className="grid gap-3 sm:grid-cols-2 xl:grid-cols-5">
            {data.metrics.outcomes.length === 0 ? (
              <MetricCard label="Execution outcomes" value={null} detail="vigilant.execution.outcomes is not registered" />
            ) : data.metrics.outcomes.map((outcome) => (
              <MetricCard key={outcome.state} label={`Executions ${outcome.state}`} value={outcome.value} detail="Terminal outcome counter" />
            ))}
          </section>
          <section className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
            <MetricCard label="Calls audited" value={null} detail="No global call list" />
            <MetricCard label="Compliant" value={session.length ? counts.COMPLIANT : null} detail={sessionDetail(session.length)} />
            <MetricCard label="Non-compliant" value={session.length ? counts.NON_COMPLIANT : null} detail={sessionDetail(session.length)} />
            <MetricCard label="Requires review" value={session.length ? counts.REQUIRES_REVIEW : null} detail={sessionDetail(session.length)} />
            <MetricCard label="Incomplete" value={session.length ? counts.INCOMPLETE : null} detail={sessionDetail(session.length)} />
            <MetricCard label="Critical or high findings" value={session.length ? counts.criticalHigh : null} detail={sessionDetail(session.length)} />
          </section>
          {session.length > 0 ? (
            <div className="grid gap-4 xl:grid-cols-2">
              <ComplianceChart runs={session} />
              <SeverityChart runs={session} />
            </div>
          ) : (
            <div className="grid gap-4 xl:grid-cols-2">
              <EmptyState title="Compliance distribution is unavailable" detail="There is no API that returns every verification outcome. Open a call to chart the records you inspect in this session." />
              <EmptyState title="Severity distribution is unavailable" detail="There is no global findings API. Failed and warning findings appear after a call is opened." />
            </div>
          )}
          <section className="space-y-3">
            <h2 className="text-sm font-medium">Inspect a call</h2>
            <CallLookup onSubmit={(callId) => {
              rememberCallId(callId)
              navigate(`/calls/${callId}`)
            }} />
            {session.length > 0 ? (
              <>
                <p className="text-xs text-muted">These rows are calls opened in this browser, loaded from the latest-verification API. They are not a system-wide feed.</p>
                <RecentCallsTable runs={session} />
              </>
            ) : (
              <EmptyState title="No recent calls" detail="The backend does not publish a recent-call feed. A call appears here after you open it." />
            )}
          </section>
          <p className="text-xs text-muted">Counters refresh every 15 seconds. This page does not receive a live event stream.</p>
        </div>
      ) : null}
    </div>
  )
}

async function loadDashboard() {
  const metrics = await loadPlatformMetrics()
  const inspections = []
  const lookupErrors = []
  for (const callId of readOpenedCallIds()) {
    try {
      inspections.push(await getLatestVerification(callId))
    }
    catch (error) {
      if (classifyLookupError(error) === 'report') {
        lookupErrors.push({
          callId,
          status: error?.status || 0,
          message: error?.message || 'The call could not be loaded.',
        })
      }
    }
  }
  return { metrics, inspections, lookupErrors }
}

function countAudits(runs) {
  const counts = { COMPLIANT: 0, NON_COMPLIANT: 0, REQUIRES_REVIEW: 0, INCOMPLETE: 0, criticalHigh: 0 }
  for (const run of runs) {
    if (counts[run.auditStatus] != null) {
      counts[run.auditStatus] += 1
    }
    counts.criticalHigh += (run.results ?? []).filter((result) =>
      isViolation(result) && (result.severity === 'CRITICAL' || result.severity === 'HIGH')).length
  }
  return counts
}

function sessionDetail(count) {
  return count ? 'Calls opened in this browser' : 'No global audit list'
}
