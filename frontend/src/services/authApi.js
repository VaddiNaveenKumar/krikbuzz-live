export async function authenticate(signup, fields, signal) {
  const response = await fetch(signup ? '/api/auth/signup' : '/api/auth/login', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(fields), signal: AbortSignal.any([signal, AbortSignal.timeout(15000)]),
    credentials: 'omit', redirect: 'error',
  })
  if (response.status === 409) return { field: 'email', message: 'Email already registered. Sign in instead.' }
  if (response.status === 401) return { field: 'password', message: 'Incorrect email or password.' }
  if (response.status === 400) return { message: 'Check your account details and try again.' }
  if (!response.ok) throw new Error('Account request failed')
  const { token, user } = await response.json()
  if (typeof token !== 'string' || !token || typeof user?.name !== 'string' || !user.name.trim()) {
    throw new Error('Invalid account response')
  }
  return { session: { token, user } }
}

export async function revoke(token) {
  const response = await fetch('/api/auth/logout', {
    method: 'POST', headers: { Authorization: `Bearer ${token}` },
    credentials: 'omit', redirect: 'error', mode: 'same-origin', signal: AbortSignal.timeout(10000),
  })
  return response.status
}
