import { useCallback, useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'

import { assignRecordingSpeakers, commitRecording, getRecording, uploadRecording } from '../api/recordingsApi.js'
import StatusBadge from '../components/common/StatusBadge.jsx'
import Header from '../components/layout/Header.jsx'

const MAX_BYTES = 50 * 1024 * 1024
const ACCEPT = '.wav,.mp3,.flac,.ogg,.oga,.mp4,.m4a,.webm,audio/*,video/webm,video/mp4'

export default function RecordingsPage() {
  const [file, setFile] = useState(null)
  const [customerReference, setCustomerReference] = useState('')
  const [callId, setCallId] = useState('')
  const [job, setJob] = useState(null)
  const [draft, setDraft] = useState({})
  const [assignmentsSaved, setAssignmentsSaved] = useState(false)
  const [progress, setProgress] = useState(0)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const requestGate = useRef(false)

  const refresh = useCallback(async () => {
    if (!job?.jobId || requestGate.current) return
    requestGate.current = true
    try {
      const latest = await getRecording(job.jobId)
      setJob(latest)
      setDraft(Object.fromEntries((latest.segments || []).map((segment) => [segment.segmentId, segment.speaker || ''])))
      setAssignmentsSaved(true)
      setError('')
    }
    catch (requestError) {
      setError(requestError.message || 'Could not refresh recording status.')
    }
    finally {
      requestGate.current = false
    }
  }, [job?.jobId])

  useEffect(() => {
    if (!job?.jobId || !['QUEUED', 'TRANSCRIBING'].includes(job.status)) return undefined
    let cancelled = false
    let timer
    const poll = async () => {
      if (!cancelled) await refresh()
      if (!cancelled) timer = window.setTimeout(poll, 1800)
    }
    timer = window.setTimeout(poll, 1200)
    return () => {
      cancelled = true
      window.clearTimeout(timer)
    }
  }, [job?.jobId, job?.status, refresh])

  async function submitUpload(event) {
    event.preventDefault()
    setError('')
    if (!file) return setError('Select an audio file first.')
    if (file.size > MAX_BYTES) return setError('The file exceeds the 50 MB upload limit.')
    if (!customerReference.trim()) return setError('Enter a customer reference.')
    setBusy(true)
    setProgress(0)
    try {
      const created = await uploadRecording({
        file,
        customerReference: customerReference.trim(),
        callId: callId.trim() || undefined,
        onProgress: setProgress,
      })
      const details = await getRecording(created.jobId)
      setJob(details)
      setDraft(Object.fromEntries((details.segments || []).map((segment) => [segment.segmentId, segment.speaker || ''])))
      setAssignmentsSaved(true)
    }
    catch (requestError) {
      setError(requestError.message || 'The recording could not be uploaded.')
    }
    finally {
      setBusy(false)
    }
  }

  function changeSpeaker(segmentId, speaker) {
    setDraft((current) => ({ ...current, [segmentId]: speaker }))
    setAssignmentsSaved(false)
  }

  async function saveAssignments() {
    if (!job) return
    setBusy(true)
    setError('')
    try {
      const assignments = Object.entries(draft)
        .filter(([, speaker]) => speaker)
        .map(([segmentId, speaker]) => ({ segmentId, speaker }))
      const updated = await assignRecordingSpeakers(job.jobId, assignments)
      setJob(updated)
      setDraft(Object.fromEntries((updated.segments || []).map((segment) => [segment.segmentId, segment.speaker || ''])))
      setAssignmentsSaved(true)
    }
    catch (requestError) {
      setError(requestError.message || 'Speaker assignments could not be saved.')
    }
    finally {
      setBusy(false)
    }
  }

  async function commit() {
    if (!job) return
    setBusy(true)
    setError('')
    try {
      const committed = await commitRecording(job.jobId)
      setJob((current) => ({ ...current, status: committed.status }))
    }
    catch (requestError) {
      setError(requestError.message || 'The transcript could not be committed.')
    }
    finally {
      setBusy(false)
    }
  }

  const segments = job?.segments || []
  const assignedCount = segments.filter((segment) => draft[segment.segmentId]).length
  const allAssigned = segments.length > 0 && assignedCount === segments.length
  const canEdit = job?.status === 'TRANSCRIBED'

  return (
    <div className="space-y-5">
      <Header title="Recordings" detail="Upload audio, review the generated transcript, assign each speaker yourself, then commit it to the call event pipeline." />

      <section className="rounded-md border border-line bg-panel p-4 sm:p-5">
        <h2 className="text-base font-semibold">Upload a recording</h2>
        <form className="mt-4 grid gap-4 sm:grid-cols-2" onSubmit={submitUpload}>
          <label className="space-y-1 text-sm sm:col-span-2">
            <span>Audio file</span>
            <input
              type="file"
              accept={ACCEPT}
              onChange={(event) => setFile(event.target.files?.[0] || null)}
              className="block w-full rounded-md border border-line bg-panel-2 px-3 py-2 text-sm file:mr-3 file:rounded file:border-0 file:bg-panel file:px-3 file:py-1.5 file:text-text"
            />
            {file ? <span className="block text-xs text-muted">{file.name} · {formatBytes(file.size)}</span> : null}
          </label>
          <label className="space-y-1 text-sm">
            <span>Customer reference</span>
            <input required maxLength={100} value={customerReference} onChange={(event) => setCustomerReference(event.target.value)} className="w-full rounded-md border border-line bg-panel-2 px-3 py-2" />
          </label>
          <label className="space-y-1 text-sm">
            <span>Call ID <span className="text-muted">(optional)</span></span>
            <input value={callId} onChange={(event) => setCallId(event.target.value)} placeholder="Generated if empty" className="w-full rounded-md border border-line bg-panel-2 px-3 py-2 font-mono text-xs" />
          </label>
          <div className="flex items-center gap-3 sm:col-span-2">
            <button disabled={busy} className="rounded-md bg-info px-4 py-2 text-sm font-semibold text-ink disabled:opacity-50">{busy ? 'Working…' : 'Upload recording'}</button>
            {busy && progress > 0 ? <span className="text-sm text-muted">Upload {progress}%</span> : null}
          </div>
        </form>
      </section>

      {error ? <p className="rounded-md border border-critical/40 bg-panel px-4 py-3 text-sm text-critical" role="alert">{error}</p> : null}

      {job ? (
        <section className="space-y-4 rounded-md border border-line bg-panel p-4 sm:p-5">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <h2 className="text-base font-semibold">Recording job</h2>
              <p className="mt-1 text-xs text-muted">Job <span className="font-mono">{job.jobId}</span></p>
              <p className="text-xs text-muted">Call <span className="font-mono">{job.callId}</span></p>
            </div>
            <div className="flex items-center gap-2">
              <StatusBadge value={job.status} />
              <button type="button" onClick={refresh} disabled={busy} className="rounded-md border border-line px-3 py-1.5 text-sm">Refresh</button>
            </div>
          </div>
          {job.failureCode ? <p className="rounded border border-critical/40 px-3 py-2 text-sm text-critical">Transcription failed: {job.failureCode}</p> : null}
          {job.status === 'TRANSCRIBED' || job.status === 'COMMITTED' ? (
            <>
              <div className="flex flex-wrap items-center justify-between gap-2 border-t border-line pt-4">
                <div>
                  <h3 className="font-semibold">Transcript review</h3>
                  <p className="text-xs text-muted">{job.model || 'Model unavailable'} · {job.provider || 'Provider unavailable'} · {job.language || 'Language unavailable'}</p>
                </div>
                <p className="text-sm text-muted">{assignedCount} / {segments.length} segments assigned</p>
              </div>
              <p className="text-xs text-muted">Speaker labels are assigned by the auditor. Confidence reflects the transcription engine score, not factual correctness.</p>
              <ol className="space-y-3">
                {segments.map((segment) => (
                  <li key={segment.segmentId} className="rounded-md border border-line bg-panel-2 p-3">
                    <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-muted">
                      <span>Segment {segment.index + 1} · {formatTime(segment.startMs)}–{formatTime(segment.endMs)}</span>
                      <span>{segment.confidence == null ? 'Confidence unavailable' : `Engine confidence ${Math.round(segment.confidence * 100)}%`}</span>
                    </div>
                    <p className="my-3 whitespace-pre-wrap text-sm">{segment.text}</p>
                    {canEdit ? (
                      <label className="flex items-center gap-2 text-sm">
                        <span>Speaker</span>
                        <select value={draft[segment.segmentId] || ''} onChange={(event) => changeSpeaker(segment.segmentId, event.target.value)} className="rounded border border-line bg-panel px-2 py-1">
                          <option value="">Unassigned</option>
                          <option value="CUSTOMER">CUSTOMER</option>
                          <option value="AGENT">AGENT</option>
                        </select>
                      </label>
                    ) : (
                      <p className="text-xs text-muted">Speaker: {segment.speaker || 'Unassigned'}</p>
                    )}
                  </li>
                ))}
              </ol>
              {canEdit ? (
                <div className="flex flex-wrap gap-2">
                  <button type="button" disabled={busy || assignmentsSaved} onClick={saveAssignments} className="rounded-md border border-line px-3 py-2 text-sm disabled:opacity-40">Save speaker assignments</button>
                  <button type="button" disabled={busy || !allAssigned || !assignmentsSaved} onClick={commit} className="rounded-md bg-info px-3 py-2 text-sm font-semibold text-ink disabled:opacity-40">Commit transcript</button>
                  {!allAssigned ? <span className="self-center text-xs text-muted">Assign every segment before commitment.</span> : null}
                </div>
              ) : null}
              {job.status === 'COMMITTED' ? <Link to={`/calls/${job.callId}`} className="inline-block rounded-md border border-line px-3 py-2 text-sm text-info">Open call</Link> : null}
            </>
          ) : null}
        </section>
      ) : null}
    </div>
  )
}

function formatTime(milliseconds) {
  const totalSeconds = Math.floor(milliseconds / 1000)
  const minutes = Math.floor(totalSeconds / 60)
  const seconds = totalSeconds % 60
  const remainder = milliseconds % 1000
  return `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}.${String(remainder).padStart(3, '0')}`
}

function formatBytes(bytes) {
  return bytes < 1024 * 1024 ? `${(bytes / 1024).toFixed(0)} KB` : `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}
