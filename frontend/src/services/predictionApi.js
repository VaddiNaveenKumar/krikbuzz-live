export async function predictionRequest(id, path, signal, token, pick) {
  const headers = {}
  if (token) headers.Authorization = `Bearer ${token}`
  if (pick) {
    headers['Content-Type'] = 'application/json'
    headers['X-Expected-Occurrence'] = String(pick.occurrence)
  }
  const response = await fetch(`/api/matches/${encodeURIComponent(id)}/${path}`, {
    method: pick ? 'POST' : 'GET', headers, credentials: 'omit', mode: 'same-origin',
    redirect: 'error', cache: 'no-store', signal: AbortSignal.any([signal, AbortSignal.timeout(8000)]),
    body: pick && JSON.stringify({ innings: pick.innings, over: pick.over, bucket: pick.bucket }),
  })
  if (!response.ok) {
    const detail = await response.json().catch(() => null)
    throw Object.assign(new Error('Prediction request failed'), { status: response.status, code: detail?.error })
  }
  const result = await response.json()
  if (path === 'leaderboard') {
    if (!Array.isArray(result?.leaders)) throw new Error('Invalid leaderboard')
  } else {
    const target = result?.target ?? result
    if (!Number.isSafeInteger(target?.occurrence) || !Number.isSafeInteger(target.over)
      || (token && !pick && (!Array.isArray(result.pending) || !Array.isArray(result.latest)))) {
      throw new Error('Invalid prediction state')
    }
  }
  return result
}
