import { useEffect, useRef, useState } from 'react'
import { subscribe } from '../services/liveFeed.js'
import { useApiHealth } from './useApiHealth.js'

export function useLiveMatch() {
  const health = useApiHealth()
  const [feed, setFeed] = useState({ status: 'Connecting…' })
  const subscription = useRef(null)
  useEffect(() => {
    const connection = subscribe(setFeed)
    subscription.current = connection
    return () => connection.stop()
  }, [])

  function retry() {
    if (!feed.busy) {
      subscription.current.retry()
      health.retry()
    }
  }

  return { ...feed, retry, health: health.status }
}
