import { severityTone } from '../../utils/status.js'

const tones = {
  critical: 'text-critical',
  review: 'text-review',
  info: 'text-info',
  neutral: 'text-muted',
}

export default function SeverityBadge({ severity }) {
  return (
    <span className={`text-xs font-semibold tracking-wide ${tones[severityTone(severity)]}`}>
      {severity || '—'}
    </span>
  )
}
