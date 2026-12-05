import { useRef, useState } from 'react'
import { Link } from 'react-router-dom'

import { getVerificationHistory } from '../api/verificationApi.js'
import CallLookup from '../components/calls/CallLookup.jsx'
import EmptyState from '../components/common/EmptyState.jsx'
import ErrorState from '../components/common/ErrorState.jsx'
import LoadingState from '../components/common/LoadingState.jsx'
import Header from '../components/layout/Header.jsx'
import VerificationHistory from '../components/verification/VerificationHistory.jsx'
import { rememberCallId } from '../utils/recentCalls.js'
import { claimRequest, releaseRequest } from '../utils/singleFlight.js'

export default function VerificationPage() {
  const gate = useRef({ active: false })
  const [state, setState] = useState({ status: 'idle', history: null, error: null, callId: null, page: 0 })

  async function openCall(callId, page = 0) {
    if (!claimRequest(gate.current)) {
      return
    }
    setState((current) => ({ ...current, status: 'loading', error: null, callId, page }))
    rememberCallId(callId)
    try {
      const history = await getVerificationHistory(callId, page, 10)
      setState({ status: 'ready', history, error: null, callId, page })
    }
    catch (error) {
      setState({ status: 'error', history: null, error, callId, page })
    }
    finally {
      releaseRequest(gate.current)
    }
  }

  return (
    <div className="space-y-5">
      <Header
        title="Verification"
        detail="History is available per call. Job state is reported globally on the System page as open verification jobs. There is no API that lists every run."
      />
      <CallLookup submitLabel="Load history" onSubmit={(callId) => openCall(callId, 0)} />
      {state.status === 'idle' ? <EmptyState title="No call selected" detail="Enter a call ID to page through its verification runs." /> : null}
      {state.status === 'loading' ? <LoadingState label="Loading verification history" /> : null}
      {state.status === 'error' ? (
        <ErrorState error={state.error} onRetry={state.callId ? () => openCall(state.callId, state.page) : undefined} />
      ) : null}
      {state.status === 'ready' && state.history ? (
        <div className="space-y-4">
          <VerificationHistory history={state.history} callId={state.callId} />
          <div className="flex gap-2">
            <button
              type="button"
              disabled={state.page <= 0}
              onClick={() => openCall(state.callId, state.page - 1)}
              className="rounded-md border border-line px-3 py-1.5 text-sm disabled:opacity-40"
            >
              Previous
            </button>
            <button
              type="button"
              disabled={(state.page + 1) * state.history.size >= state.history.total}
              onClick={() => openCall(state.callId, state.page + 1)}
              className="rounded-md border border-line px-3 py-1.5 text-sm disabled:opacity-40"
            >
              Next
            </button>
            <Link className="rounded-md border border-line px-3 py-1.5 text-sm text-info" to={`/calls/${state.callId}`}>
              Open latest audit
            </Link>
          </div>
          <p className="text-xs text-muted">
            Open jobs, worker failures, and verification latency are Actuator metrics. They are not tied to this call.
          </p>
        </div>
      ) : null}
    </div>
  )
}
