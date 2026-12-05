import { api } from './axiosClient.js'
import { normalizeError } from '../utils/errors.js'
import { healthDocument } from '../utils/health.js'

export function getHealth() {
  return api.get('/actuator/health', {
    validateStatus: (status) => status === 200 || status === 503,
  }).then((response) => {
    const health = healthDocument(response.status, response.data)
    if (!health) {
      throw normalizeError({ response: { status: response.status, data: response.data } })
    }
    return health
  })
}

export function getInfo() {
  return api.get('/actuator/info').then((response) => response.data)
}

export function listMetricNames() {
  return api.get('/actuator/metrics').then((response) => response.data?.names ?? [])
}

export function getMetric(name, tag) {
  const params = tag ? { tag } : undefined
  return api.get(`/actuator/metrics/${encodeURIComponent(name)}`, { params }).then((response) => response.data)
}
