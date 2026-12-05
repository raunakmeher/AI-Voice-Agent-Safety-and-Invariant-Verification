import { getHealth, getInfo, getMetric, listMetricNames } from '../api/monitoringApi.js'
import ErrorState from '../components/common/ErrorState.jsx'
import LoadingState from '../components/common/LoadingState.jsx'
import StatusBadge from '../components/common/StatusBadge.jsx'
import MetricCard from '../components/dashboard/MetricCard.jsx'
import Header from '../components/layout/Header.jsx'
import { usePolling } from '../hooks/usePolling.js'
import { metricValue } from '../utils/format.js'
import { healthComponents, loadExecutionOutcomes, PLATFORM_METRICS } from '../utils/operations.js'

const POLL_MS = 15000

const EXTRA = [
  { name: 'vigilant.consumer.latency', label: 'Processing samples' },
  { name: 'vigilant.verification.latency', label: 'Verification samples' },
]

export default function SystemHealthPage() {
  const monitor = usePolling(loadHealth, POLL_MS)
  const data = monitor.data
  return (
    <div className="space-y-6">
      <Header
        title="System"
        detail="Health, info, and metrics from the Actuator endpoints. Indicator details that could contain exceptions are not shown."
        refreshedAt={monitor.refreshedAt}
        refreshing={monitor.status === 'refreshing'}
        onRefresh={monitor.refresh}
      />
      {monitor.status === 'loading' && !data ? <LoadingState label="Loading health" /> : null}
      {monitor.status === 'error' && !data ? <ErrorState error={monitor.error} onRetry={monitor.refresh} /> : null}
      {data ? (
        <>
          {monitor.status === 'error' ? <ErrorState error={monitor.error} onRetry={monitor.refresh} /> : null}
          <section className="rounded-md border border-line bg-panel p-4">
            <div className="flex items-center gap-3">
              <h2 className="text-sm font-medium">Application</h2>
              <StatusBadge value={data.health?.status || 'UNKNOWN'} kind="health" />
            </div>
            {data.health?.status && data.health.status !== 'UP' ? (
              <p className="mt-3 text-sm text-muted">Actuator reported {data.health.status}.</p>
            ) : null}
            <ul className="mt-4 grid gap-2 sm:grid-cols-2">
              {data.components.length === 0 ? (
                <li className="text-sm text-muted">No component indicators were returned.</li>
              ) : data.components.map((component) => (
                <li key={component.name} className="flex items-center justify-between rounded-md bg-panel-2 px-3 py-2">
                  <span className="text-sm capitalize">{component.name}</span>
                  <StatusBadge value={component.status} kind="health" />
                </li>
              ))}
            </ul>
          </section>
          <section className="rounded-md border border-line bg-panel p-4">
            <h2 className="text-sm font-medium">Application info</h2>
            {data.infoLines.length === 0 ? (
              <p className="mt-2 text-sm text-muted">The info endpoint did not publish any fields.</p>
            ) : (
              <dl className="mt-3 space-y-2">
                {data.infoLines.map((line) => (
                  <div key={line.label}>
                    <dt className="text-xs uppercase tracking-wide text-muted">{line.label}</dt>
                    <dd className="text-sm">{line.value}</dd>
                  </div>
                ))}
              </dl>
            )}
          </section>
          <section className="grid gap-3 sm:grid-cols-2 xl:grid-cols-5">
            {data.outcomes.length === 0 ? (
              <MetricCard label="Execution outcomes" value={null} detail="vigilant.execution.outcomes is not registered" />
            ) : data.outcomes.map((outcome) => (
              <MetricCard key={outcome.state} label={`Executions ${outcome.state}`} value={outcome.value} detail="Terminal outcome counter" />
            ))}
          </section>
          <section className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
            {data.cards.map((card) => (
              <MetricCard
                key={card.name}
                label={card.label}
                value={card.value}
                detail={card.unavailable ? 'Not registered' : card.detail}
              />
            ))}
          </section>
          <p className="text-xs text-muted">Health refreshes every 15 seconds. Kafka or the database being down is reported by Actuator, not inferred here.</p>
        </>
      ) : null}
    </div>
  )
}

async function loadHealth() {
  const [health, info, names] = await Promise.all([getHealth(), getInfo(), listMetricNames()])
  const available = new Set(names)
  const outcomes = available.has('vigilant.execution.outcomes') ? await loadExecutionOutcomes() : []
  const cards = []
  for (const metric of [...PLATFORM_METRICS, ...EXTRA]) {
    if (!available.has(metric.name)) {
      cards.push({ ...metric, value: null, unavailable: true, detail: 'Not registered' })
      continue
    }
    const body = await getMetric(metric.name)
    cards.push({
      ...metric,
      value: metricValue(body),
      unavailable: false,
      detail: metric.name.endsWith('latency') ? 'Recorded samples' : 'Actuator',
    })
  }
  return {
    health,
    components: healthComponents(health),
    infoLines: flattenInfo(info),
    cards,
    outcomes,
  }
}

function flattenInfo(info, prefix = '') {
  if (!info || typeof info !== 'object') {
    return []
  }
  return Object.entries(info).flatMap(([key, value]) => {
    const label = prefix ? `${prefix}.${key}` : key
    if (value && typeof value === 'object') {
      return flattenInfo(value, label)
    }
    if (typeof value === 'string' || typeof value === 'number' || typeof value === 'boolean') {
      return [{ label, value: String(value) }]
    }
    return []
  }).slice(0, 20)
}
