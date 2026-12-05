import { getMetric, listMetricNames } from '../api/monitoringApi.js'
import { metricValue } from './format.js'

export { healthComponents } from './health.js'

export const PLATFORM_METRICS = [
  { name: 'vigilant.consumer.processed', label: 'Events processed' },
  { name: 'vigilant.consumer.deferred', label: 'Deferred events' },
  { name: 'vigilant.consumer.failures', label: 'Processing failures' },
  { name: 'vigilant.consumer.dlq', label: 'Dead letters sent' },
  { name: 'vigilant.consumer.duplicates', label: 'Duplicate deliveries' },
  { name: 'vigilant.outbox.unpublished', label: 'Outbox unpublished' },
  { name: 'vigilant.outbox.published', label: 'Outbox published' },
  { name: 'vigilant.outbox.publish.failures', label: 'Outbox publish failures' },
  { name: 'vigilant.verification.jobs.open', label: 'Open verification jobs' },
  { name: 'vigilant.verification.worker.failures', label: 'Verification worker failures' },
]

const EXECUTION_STATES = ['SUCCEEDED', 'FAILED', 'DENIED', 'OUTCOME_UNKNOWN', 'EXECUTING']

export async function loadPlatformMetrics() {
  const names = await listMetricNames()
  const available = new Set(names)
  const cards = []
  for (const metric of PLATFORM_METRICS) {
    if (!available.has(metric.name)) {
      cards.push({ ...metric, value: null, unavailable: true })
      continue
    }
    const body = await getMetric(metric.name)
    cards.push({ ...metric, value: metricValue(body), unavailable: false })
  }
  const outcomes = available.has('vigilant.execution.outcomes')
    ? await loadExecutionOutcomes()
    : []
  return { names, cards, outcomes }
}

export async function loadExecutionOutcomes() {
  const summary = await getMetric('vigilant.execution.outcomes')
  const advertised = summary?.availableTags?.find((tag) => tag.tag === 'state')?.values ?? EXECUTION_STATES
  const states = EXECUTION_STATES.filter((state) => advertised.includes(state))
  const rows = []
  for (const state of states) {
    const body = await getMetric('vigilant.execution.outcomes', `state:${state}`)
    rows.push({ state, value: metricValue(body) ?? 0 })
  }
  return rows
}

