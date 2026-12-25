import { useEffect, useState } from 'react'
import { checkHealth } from '../services/healthApi.js'

export function useApiHealth() {
  const [status, setStatus] = useState('checking')
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    const { signal } = controller

    async function connect() {
      try {
        await checkHealth(signal)
        if (!signal.aborted) setStatus('available')
      } catch {
        if (!signal.aborted) setStatus('unavailable')
      }
    }

    // Let Strict Mode clean up its first effect before sending a request.
    const start = setTimeout(connect, 0)
    return () => {
      clearTimeout(start)
      controller.abort()
    }
  }, [attempt])

  function retry() {
    setStatus('checking')
    setAttempt(previous => previous + 1)
  }

  return { status, retry, retrying: status === 'checking' && attempt > 0 }
}
