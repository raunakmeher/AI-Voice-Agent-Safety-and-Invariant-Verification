export function healthDocument(status, body) {
  if ((status !== 200 && status !== 503) || !body || typeof body !== 'object' || Array.isArray(body)) {
    return null
  }
  if (typeof body.status !== 'string' || body.status.length === 0) {
    return null
  }
  return body
}

// Actuator v3 nests indicators under components. v2, returned for Accept: application/json, uses details.
export function healthComponents(health) {
  const components = componentMap(health?.components) ?? componentMap(health?.details)
  if (!components) {
    return []
  }
  return Object.entries(components).map(([name, value]) => ({
    name,
    status: typeof value?.status === 'string' && value.status.length > 0 ? value.status : 'UNKNOWN',
  }))
}

function componentMap(value) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return null
  }
  return value
}
