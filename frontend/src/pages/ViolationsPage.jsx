import { useMemo, useRef, useState } from 'react'

import { getLatestVerification } from '../api/verificationApi.js'
import CallLookup from '../components/calls/CallLookup.jsx'
import EmptyState from '../components/common/EmptyState.jsx'
import ErrorState from '../components/common/ErrorState.jsx'
import LoadingState from '../components/common/LoadingState.jsx'
import Header from '../components/layout/Header.jsx'
import ViolationsTable from '../components/violations/ViolationsTable.jsx'
import { rememberCallId } from '../utils/recentCalls.js'
import { claimRequest, releaseRequest } from '../utils/singleFlight.js'
import { isViolation, SEVERITIES, VERIFIERS } from '../utils/status.js'

export default function ViolationsPage() {
  const gate = useRef({ active: false })
  const [state, setState] = useState({
    status: 'idle',
    run: null,
    error: null,
    severity: 'ALL',
    verifier: 'ALL',
    code: '',
    callId: null,
  })

  async function openCall(callId) {
    if (!claimRequest(gate.current)) {
      return
    }
    setState((current) => ({ ...current, status: 'loading', error: null, callId }))
    rememberCallId(callId)
    try {
      const run = await getLatestVerification(callId)
      setState((current) => ({ ...current, status: 'ready', run, error: null, callId }))
    }
    catch (error) {
      setState((current) => ({ ...current, status: 'error', run: null, error, callId }))
    }
    finally {
      releaseRequest(gate.current)
    }
  }

  const findings = useMemo(() => {
    const rows = (state.run?.results ?? []).filter(isViolation)
    return rows.filter((finding) => {
      if (state.severity !== 'ALL' && finding.severity !== state.severity) return false
      if (state.verifier !== 'ALL' && finding.verifierName !== state.verifier) return false
      if (state.code && !finding.reasonCode.toLowerCase().includes(state.code.trim().toLowerCase())) return false
      return true
    })
  }, [state.run, state.severity, state.verifier, state.code])

  return (
    <div className="space-y-5">
      <Header
        title="Findings"
        detail="Failed and warning findings for one call. Inconclusive and not-applicable results are excluded. There is no global findings feed."
      />
      <CallLookup submitLabel="Load findings" onSubmit={openCall} />
      {state.status === 'idle' ? <EmptyState title="No call selected" detail="Look up a call ID to list its failed and warning findings." /> : null}
      {state.status === 'loading' ? <LoadingState label="Loading findings" /> : null}
      {state.status === 'error' ? (
        <ErrorState error={state.error} onRetry={state.callId ? () => openCall(state.callId) : undefined} />
      ) : null}
      {state.status === 'ready' && state.run ? (
        <div className="space-y-4">
          <div className="flex flex-wrap gap-3 text-sm">
            <Filter label="Severity" value={state.severity} onChange={(severity) => setState((current) => ({ ...current, severity }))}>
              <option value="ALL">All</option>
              {SEVERITIES.map((severity) => <option key={severity} value={severity}>{severity}</option>)}
            </Filter>
            <Filter label="Verifier" value={state.verifier} onChange={(verifier) => setState((current) => ({ ...current, verifier }))}>
              <option value="ALL">All</option>
              {VERIFIERS.map((verifier) => <option key={verifier.name} value={verifier.name}>{verifier.label}</option>)}
            </Filter>
            <label className="text-muted">
              Code
              <input
                value={state.code}
                onChange={(event) => setState((current) => ({ ...current, code: event.target.value }))}
                className="ml-2 rounded-md border border-line bg-ink px-2 py-1 font-mono text-xs text-text"
              />
            </label>
          </div>
          {findings.length === 0 ? (
            <EmptyState title="No failed or warning findings" detail="This latest run has no findings in the current filter." />
          ) : (
            <ViolationsTable findings={findings} callId={state.run.callId} />
          )}
        </div>
      ) : null}
    </div>
  )
}

function Filter({ label, value, onChange, children }) {
  return (
    <label className="text-muted">
      {label}
      <select
        value={value}
        onChange={(event) => onChange(event.target.value)}
        className="ml-2 rounded-md border border-line bg-ink px-2 py-1 text-text"
      >
        {children}
      </select>
    </label>
  )
}
