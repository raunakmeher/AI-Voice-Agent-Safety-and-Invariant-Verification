import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useParams } from 'react-router-dom'

import { getLatestVerification, getVerificationHistory, getVerificationRun } from '../api/verificationApi.js'
import CallTimeline from '../components/calls/CallTimeline.jsx'
import EmptyState from '../components/common/EmptyState.jsx'
import ErrorState from '../components/common/ErrorState.jsx'
import LoadingState from '../components/common/LoadingState.jsx'
import Header from '../components/layout/Header.jsx'
import VerificationHistory from '../components/verification/VerificationHistory.jsx'
import VerificationSummary from '../components/verification/VerificationSummary.jsx'
import VerifierResults from '../components/verification/VerifierResults.jsx'
import { isUuid } from '../utils/format.js'
import { rememberCallId } from '../utils/recentCalls.js'
import { claimRequest, releaseRequest } from '../utils/singleFlight.js'

const HISTORY_PAGE_SIZE = 10

export default function CallDetailsPage() {
  const { callId, runId } = useParams()
  const historyGate = useRef({ active: false })
  const [state, setState] = useState({
    status: 'loading',
    run: null,
    latestId: null,
    history: null,
    error: null,
    historyError: null,
    refreshedAt: null,
  })

  const loadHistory = useCallback(async (page) => {
    if (!isUuid(callId) || !claimRequest(historyGate.current)) {
      return
    }
    setState((current) => ({ ...current, historyError: null }))
    try {
      const history = await getVerificationHistory(callId, page, HISTORY_PAGE_SIZE)
      setState((current) => ({ ...current, history, historyError: null }))
    }
    catch (error) {
      setState((current) => ({ ...current, historyError: error }))
    }
    finally {
      releaseRequest(historyGate.current)
    }
  }, [callId])

  const load = useCallback(async () => {
    if (!isUuid(callId) || (runId && !isUuid(runId))) {
      setState({
        status: 'invalid',
        run: null,
        latestId: null,
        history: null,
        error: null,
        historyError: null,
        refreshedAt: null,
      })
      return
    }
    setState((current) => ({ ...current, status: current.run ? 'refreshing' : 'loading', error: null, historyError: null }))
    rememberCallId(callId)
    try {
      const [latest, history, selected] = await Promise.all([
        getLatestVerification(callId),
        getVerificationHistory(callId, 0, HISTORY_PAGE_SIZE),
        runId ? getVerificationRun(runId) : Promise.resolve(null),
      ])
      if (selected && selected.callId !== callId) {
        setState({
          status: 'error',
          run: null,
          latestId: latest.runId,
          history,
          error: { status: 404, message: 'That run belongs to a different call.' },
          historyError: null,
          refreshedAt: null,
        })
        return
      }
      setState({
        status: 'ready',
        run: selected ?? latest,
        latestId: latest.runId,
        history,
        error: null,
        historyError: null,
        refreshedAt: new Date(),
      })
    }
    catch (error) {
      setState((current) => ({ ...current, status: 'error', error }))
    }
  }, [callId, runId])

  useEffect(() => {
    load()
  }, [load])

  return (
    <div className="space-y-5">
      <Header
        title="Call audit"
        detail="The displayed status is the stored verification result. This page cannot change it."
        refreshedAt={state.refreshedAt}
        refreshing={state.status === 'refreshing'}
        onRefresh={load}
      />
      <p className="text-sm text-muted">
        <Link className="text-info hover:underline" to="/calls">Back to calls</Link>
      </p>
      {state.status === 'invalid' ? <EmptyState title="The call ID is not a UUID" /> : null}
      {state.status === 'loading' ? <LoadingState label="Loading audit" /> : null}
      {state.status === 'error' ? <ErrorState error={state.error} onRetry={load} /> : null}
      {state.run ? (
        <div className="space-y-5">
          <VerificationSummary run={state.run} current={!runId || state.run.runId === state.latestId} />
          <VerifierResults results={state.run.results} />
          <CallTimeline />
          {state.historyError ? (
            <ErrorState
              error={state.historyError}
              onRetry={() => loadHistory(state.history?.page ?? 0)}
            />
          ) : null}
          {state.history ? (
            <>
              <VerificationHistory history={state.history} callId={callId} activeRunId={state.run.runId} />
              <div className="flex gap-2">
                <button
                  type="button"
                  disabled={state.history.page <= 0}
                  onClick={() => loadHistory(state.history.page - 1)}
                  className="rounded-md border border-line px-3 py-1.5 text-sm disabled:opacity-40"
                >
                  Previous
                </button>
                <button
                  type="button"
                  disabled={(state.history.page + 1) * state.history.size >= state.history.total}
                  onClick={() => loadHistory(state.history.page + 1)}
                  className="rounded-md border border-line px-3 py-1.5 text-sm disabled:opacity-40"
                >
                  Next
                </button>
              </div>
            </>
          ) : null}
        </div>
      ) : null}
    </div>
  )
}
