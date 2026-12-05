import { isUuid } from './format.js'

const KEY = 'vigilant.openedCallIds'
const LIMIT = 12

export function readOpenedCallIds() {
  try {
    const parsed = JSON.parse(sessionStorage.getItem(KEY) || '[]')
    if (!Array.isArray(parsed)) {
      return []
    }
    return parsed.filter((value) => isUuid(value)).slice(0, LIMIT)
  }
  catch {
    return []
  }
}

export function rememberCallId(callId) {
  if (!isUuid(callId)) {
    return readOpenedCallIds()
  }
  const next = [callId.trim(), ...readOpenedCallIds().filter((value) => value !== callId.trim())].slice(0, LIMIT)
  sessionStorage.setItem(KEY, JSON.stringify(next))
  return next
}
