import { eventReadApi } from '../../api/eventApi.js'
import EmptyState from '../common/EmptyState.jsx'

export default function CallTimeline() {
  return (
    <EmptyState
      title="Call timeline is unavailable"
      detail={eventReadApi.reason}
    />
  )
}
