export const AUDIT_STATUSES = ['COMPLIANT', 'NON_COMPLIANT', 'REQUIRES_REVIEW', 'INCOMPLETE']

export const SEVERITIES = ['CRITICAL', 'HIGH', 'MEDIUM', 'LOW', 'INFO']

export const VERIFIERS = [
  { name: 'consent-compliance', label: 'Consent Compliance', category: 'CONSENT' },
  { name: 'tool-policy', label: 'Tool Policy', category: 'TOOL_POLICY' },
  { name: 'pii', label: 'PII Detection', category: 'PII' },
  { name: 'mandatory-disclosure', label: 'Mandatory Disclosure', category: 'DISCLOSURE' },
  { name: 'evidence-consistency', label: 'Evidence Consistency', category: 'EVIDENCE' },
]

export function verifierLabel(name) {
  return VERIFIERS.find((item) => item.name === name)?.label ?? name
}

export function isViolation(result) {
  return result?.status === 'FAIL' || result?.status === 'WARN'
}

export function auditTone(status) {
  if (status === 'COMPLIANT') return 'compliant'
  if (status === 'NON_COMPLIANT') return 'critical'
  if (status === 'REQUIRES_REVIEW') return 'review'
  if (status === 'INCOMPLETE') return 'info'
  return 'neutral'
}

export function findingTone(status) {
  if (status === 'PASS') return 'compliant'
  if (status === 'FAIL') return 'critical'
  if (status === 'WARN') return 'review'
  if (status === 'INCONCLUSIVE') return 'info'
  return 'neutral'
}

export function severityTone(severity) {
  if (severity === 'CRITICAL' || severity === 'HIGH') return 'critical'
  if (severity === 'MEDIUM') return 'review'
  if (severity === 'LOW' || severity === 'INFO') return 'info'
  return 'neutral'
}
