const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

export function isUuid(value) {
  return typeof value === 'string' && UUID.test(value.trim())
}

export function shortId(value) {
  if (typeof value !== 'string' || value.length < 8) {
    return value || '—'
  }
  return `${value.slice(0, 8)}…${value.slice(-4)}`
}

export function formatTime(value) {
  if (!value) {
    return '—'
  }
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) {
    return '—'
  }
  return new Intl.DateTimeFormat(undefined, {
    dateStyle: 'medium',
    timeStyle: 'medium',
  }).format(date)
}

export function metricValue(metric) {
  const measurements = Array.isArray(metric?.measurements) ? metric.measurements : []
  const preferred = measurements.find((item) => item.statistic === 'VALUE')
    ?? measurements.find((item) => item.statistic === 'COUNT')
  return typeof preferred?.value === 'number' ? preferred.value : null
}
