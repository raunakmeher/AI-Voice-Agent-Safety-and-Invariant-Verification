import { useState } from 'react'

import { isUuid } from '../../utils/format.js'

export default function CallLookup({ initialValue = '', onSubmit, submitLabel = 'Open call' }) {
  const [value, setValue] = useState(initialValue)
  const [localError, setLocalError] = useState('')

  function submit(event) {
    event.preventDefault()
    const callId = value.trim()
    if (!isUuid(callId)) {
      setLocalError('Enter a call ID in UUID form.')
      return
    }
    setLocalError('')
    onSubmit(callId)
  }

  return (
    <form onSubmit={submit} className="flex flex-col gap-2 sm:flex-row sm:items-start">
      <div className="min-w-0 flex-1">
        <label htmlFor="call-id" className="sr-only">Call ID</label>
        <input
          id="call-id"
          value={value}
          onChange={(event) => setValue(event.target.value)}
          placeholder="Call ID"
          autoComplete="off"
          spellCheck="false"
          className="w-full rounded-md border border-line bg-ink px-3 py-2 font-mono text-sm text-text"
        />
        {localError ? <p className="mt-1 text-xs text-critical">{localError}</p> : null}
      </div>
      <button type="submit" className="rounded-md bg-info px-4 py-2 text-sm font-medium text-ink">
        {submitLabel}
      </button>
    </form>
  )
}
