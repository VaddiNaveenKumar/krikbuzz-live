import { addHistory, applyBall, install, readDemo } from './match.js'

async function get(path, signal) {
  const response = await fetch(path, { cache: 'no-store', signal })
  if (!response.ok) throw new Error('Feed request failed')
  return response.json()
}

export function socketUrl(since, location = window.location) {
  const scheme = location.protocol === 'https:' ? 'wss' : 'ws'
  return `${scheme}://${location.host}/ws?matchId=demo&since=${since}`
}

export function subscribe(render) {
  // This closure advances synchronously even when React batches multiple frames.
  let state = {}
  let active
  let timer
  let failures = 0
  let status = 'Connecting…'
  let retryable = false
  let highlight

  function show(next, busy = false, openingSynced = false) {
    status = next
    if (status !== 'Live') highlight = undefined
    else retryable = false
    render({ ...state, status, busy, retryable, highlight, openingSynced })
  }

  function retire() {
    clearTimeout(timer)
    const previous = active
    active = undefined
    previous?.controller.abort()
    previous?.socket?.close()
  }

  function pause(reason) {
    retire()
    retryable = true
    show(reason)
    if (reason !== 'Offline') {
      const delay = Math.min(30000, 1000 * 2 ** failures++) * (0.75 + Math.random() / 4)
      timer = setTimeout(connect, delay)
    }
  }

  function offline() {
    pause('Offline')
  }

  function connect(manual = false) {
    retire()
    const attempt = { controller: new AbortController() }
    active = attempt
    const { signal } = attempt.controller
    const current = () => active === attempt
    const snapshot = async () => readDemo(await get('/api/matches',
      AbortSignal.any([signal, AbortSignal.timeout(8000)])))
    const fail = () => {
      if (current()) pause(state.match ? 'Reconnecting' : 'Server unavailable')
    }

    if (manual || !retryable) show(state.match ? 'Reconnecting' : 'Connecting…', true)
    else show(status, true)
    timer = setTimeout(fail, 10000)

    async function history(through) {
      const since = Math.max(0, through - 24)
      try {
        const { balls } = await get(`/api/matches/demo/balls?since=${since}`,
          AbortSignal.any([signal, AbortSignal.timeout(8000)]))
        if (current() && Array.isArray(balls)) {
          state = addHistory(state, balls, through)
          show(status, status !== 'Live')
        }
      } catch {
        // Recent rows are optional. The snapshot and socket remain authoritative.
      }
    }

    async function start() {
      const fresh = await snapshot()
      if (!current()) return
      if (!fresh) return pause('Waiting for demo')
      if (!state.match || fresh.lastSeq < state.match.lastSeq) {
        state = install(fresh)
        if (fresh.lastSeq > fresh.currentOver.length) history(fresh.lastSeq)
      }

      const since = state.match.lastSeq
      if (fresh.lastSeq > since) show('Catching up', true)
      else show(retryable ? 'Reconnecting' : 'Connecting…', true)

      const socket = new WebSocket(socketUrl(since))
      attempt.socket = socket
      socket.onerror = socket.onclose = fail
      let high
      function progress() {
        if (high == null || state.match.lastSeq === since) return
        if (state.match.lastSeq < high) return show('Catching up', true)
        failures = 0
        show('Live')
      }

      socket.onopen = async () => {
        if (!current()) return
        try {
          // Include commits made while the handshake was in flight.
          const mark = await snapshot()
          if (!current()) return
          if (!mark || mark.lastSeq < fresh.lastSeq) return fail()
          high = mark.lastSeq
          // A paused, empty demo has no frame to prove Live. Permit only a fresh
          // opening-target check after the upgraded socket's snapshot agrees.
          if (high === 0 && state.match.lastSeq === 0 && mark.inningsId === state.match.inningsId
            && mark.currentOver.length === 0 && !mark.inningsEnded) {
            return show('Connecting…', true, true)
          }
          if (high > state.match.lastSeq) show('Catching up', true)
          progress()
        } catch {
          fail()
        }
      }

      socket.onmessage = event => {
        if (!current()) return
        let ball
        try {
          ball = JSON.parse(event.data)
        } catch {
          return
        }
        const next = applyBall(state, ball)
        if (!next) return pause('Catching up')
        if (next === state) return
        state = next
        clearTimeout(timer)
        timer = setTimeout(fail, 12000)
        highlight = status === 'Live' && !document.hidden ? ball : undefined
        if (high == null) show('Catching up', true)
        else progress()
      }
    }
    start().catch(fail)
  }

  function retry() {
    if (!active) connect(true)
  }
  function resume() {
    if (!document.hidden && navigator.onLine) connect()
  }

  timer = setTimeout(() => navigator.onLine ? connect() : offline(), 0)
  window.addEventListener('offline', offline)
  window.addEventListener('online', retry)
  document.addEventListener('visibilitychange', resume)
  return {
    retry,
    stop() {
      retire()
      window.removeEventListener('offline', offline)
      window.removeEventListener('online', retry)
      document.removeEventListener('visibilitychange', resume)
    },
  }
}
