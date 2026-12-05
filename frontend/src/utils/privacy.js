const ALLOWED_METADATA = new Set([
  'category',
  'speaker',
  'start',
  'end',
  'toolName',
  'actionId',
  'executionId',
  'disclosureId',
  'policyVersion',
  'field',
  'understandingClaimed',
  'state',
])

const SECRET = /@|\d{12,}|bearer|password|secret|token|api[_-]?key/i

export function visibleMetadata(metadata) {
  if (!metadata || typeof metadata !== 'object' || Array.isArray(metadata)) {
    return []
  }
  return Object.entries(metadata)
    .filter(([key, value]) => ALLOWED_METADATA.has(key) && isPrimitive(value))
    .map(([key, value]) => ({
      key,
      value: redact(String(value)),
    }))
}

export function redact(value) {
  if (SECRET.test(value) || value.length > 120) {
    return 'Redacted'
  }
  return value
}

function isPrimitive(value) {
  return typeof value === 'string' || typeof value === 'number' || typeof value === 'boolean'
}
