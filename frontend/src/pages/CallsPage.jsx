import { useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'

import { getLatestVerification, getVerificationHistory } from '../api/verificationApi.js'
import CallLookup from '../components/calls/CallLookup.jsx'
import CallsTable from '../components/calls/CallsTable.jsx'
import EmptyState from '../components/common/EmptyState.jsx'
import ErrorState from '../components/common/ErrorState.jsx'
import LoadingState from '../components/common/LoadingState.jsx'
import Header from '../components/layout/Header.jsx'
import VerificationHistory from '../components/verification/VerificationHistory.jsx'
import { filteredPageMessage } from '../utils/inspections.js'
import { rememberCallId } from '../utils/recentCalls.js'
import { claimRequest, releaseRequest } from '../utils/singleFlight.js'
import { AUDIT_STATUSES } from '../utils/status.js'

export default function CallsPage() {
  const navigate = useNavigate()
  const gate = useRef({ active: false })
  const [state, setState] = useState({
    status: 'idle',
    run: null,
    history: null,
    error: null,
    statusFilter: 'ALL',
    callId: null,
    page: 0,
  })

  async function openCall(callId, page = 0) {
    if (!claimRequest(gate.current)) {
      return
    }
    setState((current) => ({ ...current, status: 'loading', error: null, callId, page }))
    rememberCallId(callId)
    try {
      const [run, history] = await Promise.all([
        getLatestVerification(callId),
        getVerificationHistory(callId, page, 10),
      ])
      setState((current) => ({ ...current, status: 'ready', run, history, error: null, callId, page }))
    }
    catch (error) {
      setState((current) => ({ ...current, status: 'error', error, run: null, history: null, callId, page }))
    }
    finally {
      releaseRequest(gate.current)
    }
  }

  const visibleRuns = (state.history?.runs ?? []).filter((run) =>
    state.statusFilter === 'ALL' || run.auditStatus === state.statusFilter)
  const filteredHistory = state.history ? { ...state.history, runs: visibleRuns } : null

  return (
    <div className="space-y-5">
      <Header
        title="Calls"
        detail="Search by call ID. Event counts and processing state are not exposed by a read API, so this page shows the latest verification and its history."
      />
      <CallLookup submitLabel="Look up" onSubmit={(callId) => openCall(callId, 0)} />
      <p className="text-xs text-muted">Pagination and status filtering apply to verification history for the opened call. There is no server-side status filter.</p>
      {state.status === 'idle' ? (
        <EmptyState title="No call selected" detail="Enter a call ID to load its latest audit and history." />
      ) : null}
      {state.status === 'loading' ? <LoadingState label="Loading call audit" /> : null}
      {state.status === 'error' ? (
        <ErrorState error={state.error} onRetry={state.callId ? () => openCall(state.callId, state.page) : undefined} />
      ) : null}
      {state.status === 'ready' && state.run ? (
        <div className="space-y-4">
          <CallsTable run={state.run} />
          <label className="flex items-center gap-2 text-sm text-muted">
            Status
            <select
              value={state.statusFilter}
              onChange={(event) => setState((current) => ({ ...current, statusFilter: event.target.value }))}
              className="rounded-md border border-line bg-ink px-2 py-1 text-text"
            >
              <option value="ALL">All loaded statuses</option>
              {AUDIT_STATUSES.map((status) => (
                <option key={status} value={status}>{status}</option>
              ))}
            </select>
          </label>
          <VerificationHistory
            history={filteredHistory}
            callId={state.run.callId}
            emptyDetail={filteredPageMessage(state.statusFilter, state.history.runs.length, visibleRuns.length)}
          />
          <div className="flex gap-2">
            <button
              type="button"
              disabled={state.history.page <= 0}
              onClick={() => openCall(state.run.callId, state.history.page - 1)}
              className="rounded-md border border-line px-3 py-1.5 text-sm disabled:opacity-40"
            >
              Previous
            </button>
            <button
              type="button"
              disabled={(state.history.page + 1) * state.history.size >= state.history.total}
              onClick={() => openCall(state.run.callId, state.history.page + 1)}
              className="rounded-md border border-line px-3 py-1.5 text-sm disabled:opacity-40"
            >
              Next
            </button>
            <button
              type="button"
              onClick={() => navigate(`/calls/${state.run.callId}`)}
              className="rounded-md border border-line px-3 py-1.5 text-sm text-info"
            >
              Open full audit
            </button>
          </div>
        </div>
      ) : null}
    </div>
  )
}
