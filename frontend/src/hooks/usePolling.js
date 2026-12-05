import { useCallback, useEffect, useRef, useState } from 'react'

export function usePolling(load, intervalMs) {
  const [state, setState] = useState({
    status: 'loading',
    data: null,
    error: null,
    refreshedAt: null,
  })
  const loadRef = useRef(load)
  const activeRef = useRef(false)
  const mountedRef = useRef(true)
  loadRef.current = load

  const refresh = useCallback(async () => {
    if (activeRef.current) {
      return
    }
    activeRef.current = true
    setState((current) => ({
      ...current,
      status: current.data ? 'refreshing' : 'loading',
      error: current.data ? current.error : null,
    }))
    try {
      const data = await loadRef.current()
      if (mountedRef.current) {
        setState({ status: 'ready', data, error: null, refreshedAt: new Date() })
      }
    }
    catch (error) {
      if (mountedRef.current) {
        setState((current) => ({
          ...current,
          status: 'error',
          error,
        }))
      }
    }
    finally {
      activeRef.current = false
    }
  }, [])

  useEffect(() => {
    mountedRef.current = true
    let timer
    let cancelled = false
    const tick = async () => {
      if (cancelled) {
        return
      }
      await refresh()
      if (!cancelled) {
        timer = setTimeout(tick, intervalMs)
      }
    }
    tick()
    return () => {
      cancelled = true
      mountedRef.current = false
      clearTimeout(timer)
    }
  }, [intervalMs, refresh])

  return { ...state, refresh }
}
