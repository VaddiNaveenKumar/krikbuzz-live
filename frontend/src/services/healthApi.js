export async function checkHealth(signal) {
  const response = await fetch('/api/health', {
    method: 'GET',
    cache: 'no-store',
    signal: AbortSignal.any([signal, AbortSignal.timeout(5000)]),
  })

  const mediaType = response.headers.get('content-type')?.split(';')[0].trim().toLowerCase()
  if (response.status !== 200 || mediaType !== 'application/json') {
    throw new Error('Health check failed')
  }

  const data = await response.json()
  if (data?.status !== 'ok' || Object.keys(data).length !== 1) {
    throw new Error('Unexpected health response')
  }
}
