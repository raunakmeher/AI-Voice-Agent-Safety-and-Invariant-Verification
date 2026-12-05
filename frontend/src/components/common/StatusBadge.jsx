import { auditTone, findingTone } from '../../utils/status.js'

const tones = {
  compliant: 'bg-compliant/15 text-compliant',
  critical: 'bg-critical/15 text-critical',
  review: 'bg-review/15 text-review',
  info: 'bg-info/15 text-info',
  neutral: 'bg-panel-2 text-muted',
}

export default function StatusBadge({ value, kind = 'audit' }) {
  const tone = kind === 'finding' ? findingTone(value) : kind === 'health' ? healthTone(value) : auditTone(value)
  return (
    <span className={`inline-flex rounded px-2 py-0.5 text-xs font-medium tracking-wide ${tones[tone]}`}>
      {value || 'UNKNOWN'}
    </span>
  )
}

function healthTone(value) {
  if (value === 'UP') return 'compliant'
  if (value === 'DOWN') return 'critical'
  if (value === 'OUT_OF_SERVICE' || value === 'UNKNOWN') return 'review'
  return 'neutral'
}
