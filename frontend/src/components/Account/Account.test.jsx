import { act, fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterAll, beforeAll, expect, test, vi } from 'vitest'
import Account from './Account.jsx'
import App from '../../App.jsx'
import { deliveries, empty } from '../../test/fixtures.js'

// jsdom has no native modal lifecycle. Chrome covers inert background and Tab containment.
beforeAll(() => {
  HTMLDialogElement.prototype.showModal = function () { this.open = true }
  HTMLDialogElement.prototype.close = function () { this.open = false }
})
afterAll(() => {
  delete HTMLDialogElement.prototype.showModal
  delete HTMLDialogElement.prototype.close
})

const email = 'fan@example.test'
const password = crypto.randomUUID().slice(0, 9)
const session = () => Response.json({ token: crypto.randomUUID(), user: { name: 'Match Fan', role: 'fan' } })
const signIn = () => screen.getByRole('button', { name: 'Sign in' })
const signOut = () => screen.getByRole('button', { name: 'Sign out' })
const dialog = () => within(screen.getByRole('dialog'))
const field = label => dialog().getByLabelText(label)

async function submit(user) {
  await user.type(field('Email'), email)
  await user.type(field('Password'), password)
  await user.keyboard('{Enter}')
}

function setup(fetcher) {
  vi.stubGlobal('fetch', fetcher)
  render(<Account />)
  return userEvent.setup()
}

test('keyboard signup validates, submits trimmed details and revokes the in-memory session', async () => {
  const request = vi.fn().mockResolvedValueOnce(session()).mockResolvedValueOnce(new Response(null, { status: 204 }))
  const user = setup(request)
  await user.tab()
  await user.keyboard('{Enter}')
  expect(field('Email')).toHaveFocus()
  expect(field('Password')).toHaveAttribute('autocomplete', 'current-password')
  await user.click(dialog().getByRole('button', { name: 'Create account' }))
  expect(field('Display name')).toHaveFocus()
  expect(field('Password')).toHaveAttribute('autocomplete', 'new-password')
  await user.keyboard('{Enter}')
  expect(field('Display name')).toHaveAccessibleDescription(/display name/)
  await user.type(field('Display name'), '  Match Fan ')
  await user.keyboard('{Enter}')
  expect(field('Email')).toHaveAccessibleDescription(/valid email/)
  await user.type(field('Email'), email)
  await user.keyboard('{Enter}')
  expect(field('Password')).toHaveAccessibleDescription(/8 to 128/)
  expect(request).not.toHaveBeenCalled()
  await user.type(field('Password'), ' ' + password + ' ')
  await user.keyboard('{Enter}')
  expect(screen.getByText('Match Fan')).toBeVisible()
  expect(signOut()).toHaveFocus()
  const [path, options] = request.mock.calls[0]
  expect(path).toBe('/api/auth/signup')
  expect(JSON.parse(options.body).name).toBe('Match Fan')
  expect(JSON.parse(options.body).password === ' ' + password + ' ').toBe(true)
  expect(options.headers.Authorization).toBeUndefined()
  await user.click(signOut())
  expect(screen.queryByText('Match Fan')).toBeNull()
  const [logout, config] = request.mock.calls[1]
  expect(logout).toBe('/api/auth/logout')
  expect(config.mode).toBe('same-origin')
  expect(config.headers.Authorization.startsWith('Bearer ')).toBe(true)
  expect(screen.queryByRole('alert')).toBeNull()
})

test('duplicate, invalid login and network errors clear passwords and allow retry', async () => {
  const request = vi.fn().mockResolvedValueOnce(new Response(null, { status: 409 }))
    .mockResolvedValueOnce(new Response(null, { status: 401 }))
    .mockRejectedValueOnce(new TypeError()).mockResolvedValueOnce(session())
  const user = setup(request)
  await user.click(signIn())
  await user.click(dialog().getByRole('button', { name: 'Create account' }))
  await user.type(field('Display name'), 'Match Fan')
  await submit(user)
  expect(field('Email')).toHaveAccessibleDescription(/already registered/)
  expect(field('Password')).toHaveValue('')
  await user.click(dialog().getByRole('button', { name: /Already/ }))
  await submit(user)
  expect(screen.getByRole('alert')).toHaveTextContent(/Incorrect/)
  expect(field('Password')).toHaveAccessibleDescription(/Incorrect/)
  expect(field('Password')).toHaveValue('')
  await user.type(field('Password'), password + '{Enter}')
  expect(screen.getByRole('alert')).toHaveTextContent(/reach the server/)
  await user.type(field('Password'), password + '{Enter}')
  expect(signOut()).toHaveFocus()
  expect(request.mock.calls[3][0]).toBe('/api/auth/login')
})

test('pending submission is unique and dismissal ignores a late success', async () => {
  const late = Promise.withResolvers()
  const request = vi.fn(() => late.promise)
  const user = setup(request)
  await user.click(signIn())
  await submit(user)
  fireEvent.submit(field('Email').form)
  expect(request).toHaveBeenCalledOnce()
  expect(field('Password')).toHaveValue('')
  expect(dialog().getByRole('button', { name: /wait/ })).toHaveAttribute('aria-disabled', 'true')
  fireEvent(screen.getByRole('dialog'), new Event('cancel', { cancelable: true }))
  expect(request.mock.calls[0][1].signal.aborted).toBe(true)
  expect(signIn()).toHaveFocus()
  await act(async () => late.resolve(session()))
  expect(screen.queryByRole('dialog')).toBeNull()
  expect(screen.queryByText('Match Fan')).toBeNull()
  await user.click(signIn())
  expect(field('Password')).toHaveValue('')
})

test.each([
  [401, /Session expired/, false],
  [403, /Permission denied/, true],
  [0, /could not be confirmed/, false],
])('logout response %s handles the affected session', async (status, message, retained) => {
  const request = vi.fn().mockResolvedValueOnce(session())
  if (status) request.mockResolvedValueOnce(new Response(null, { status }))
  else request.mockRejectedValueOnce(new TypeError())
  const user = setup(request)
  await user.click(signIn())
  await submit(user)
  await user.click(signOut())
  expect(screen.getByRole('alert')).toHaveTextContent(message)
  expect(retained ? signOut() : signIn()).toBeVisible()
})

test('a stale logout error cannot clear a subsequent login', async () => {
  const slow = Promise.withResolvers()
  const user = setup(vi.fn().mockResolvedValueOnce(session()).mockReturnValueOnce(slow.promise)
    .mockResolvedValueOnce(session()))
  await user.click(signIn())
  await submit(user)
  await user.click(signOut())
  await user.click(signIn())
  await submit(user)
  await act(async () => slow.resolve(new Response(null, { status: 401 })))
  expect(signOut()).toBeVisible()
  expect(screen.queryByRole('alert')).toBeNull()
})

test('typing, signing in and signing out preserve focus, input and the same live socket', async () => {
  const sockets = []
  vi.stubGlobal('WebSocket', class {
    constructor(url) {
      this.url = url
      sockets.push(this)
    }
    close = vi.fn()
  })
  vi.stubGlobal('fetch', vi.fn(async url => {
    if (url === '/api/health') return Response.json({ status: 'ok' })
    if (url === '/api/matches') return Response.json({ matches: [empty()] })
    if (url === '/api/auth/login') return session()
    return new Response(null, { status: 204 })
  }))
  const user = userEvent.setup()
  render(<App />)
  await screen.findByText('Kochi Kites')
  const socket = sockets[0]
  await act(async () => socket.onopen())
  const balls = deliveries(empty(), [1, 2, 4, 6])
  const send = index => act(() => socket.onmessage({ data: JSON.stringify(balls[index]) }))
  send(0)
  await user.click(signIn())
  await user.type(field('Email'), email)
  send(1)
  expect(field('Email')).toHaveFocus()
  expect(field('Email')).toHaveValue(email)
  expect(screen.getByText('Score').nextElementSibling).toHaveTextContent('3/0')
  await user.type(field('Password'), password + '{Enter}')
  send(2)
  await user.click(signOut())
  send(3)
  expect(screen.getByText('Score').nextElementSibling).toHaveTextContent('13/0')
  expect(socket.url).toMatch(/ws\?matchId=demo&since=0$/)
  expect(socket.close).not.toHaveBeenCalled()
  expect(sockets).toHaveLength(1)
})

test('an empty demo needs the post-upgrade mark and a fresh fan read before the first pick', async () => {
  const sockets = []
  vi.stubGlobal('WebSocket', class {
    constructor() { sockets.push(this) }
    close = vi.fn()
  })
  const target = { game: 1, innings: 1, occurrence: 1, over: 1, seq: 0 }
  const mark = Promise.withResolvers()
  const fresh = Promise.withResolvers()
  const mine = { target, pending: [], latest: [] }
  const post = vi.fn(() => Response.json({ ...target, bucket: '6-10' }))
  let snapshots = 0
  let reads = 0
  vi.stubGlobal('fetch', vi.fn(async (url, options) => {
    if (url === '/api/health') return Response.json({ status: 'ok' })
    if (url === '/api/matches') return snapshots++ ? mark.promise : Response.json({ matches: [empty()] })
    if (url === '/api/auth/login') return session()
    if (url.endsWith('leaderboard')) return Response.json({ leaders: [] })
    if (url.endsWith('prediction-target')) return Response.json(target)
    if (options.method === 'POST') return post(JSON.parse(options.body))
    return ++reads === 2 ? fresh.promise : Response.json(mine)
  }))
  const user = userEvent.setup()
  render(<App />)
  await screen.findByText('Kochi Kites')
  await user.click(signIn())
  await submit(user)
  const bucket = screen.getByRole('button', { name: '6-10' })
  expect(bucket).toHaveAttribute('aria-disabled', 'true')
  const opening = sockets[0].onopen()
  expect(bucket).toHaveAttribute('aria-disabled', 'true')
  await act(async () => {
    mark.resolve(Response.json({ matches: [empty()] }))
    await opening
  })
  expect(reads).toBe(2)
  expect(bucket).toHaveAttribute('aria-disabled', 'true')
  await act(async () => fresh.resolve(Response.json(mine)))
  expect(screen.getByRole('status')).toHaveAccessibleName('Connecting…')
  await user.click(bucket)
  await user.click(screen.getByRole('button', { name: 'Submit prediction' }))
  expect(post).toHaveBeenCalledExactlyOnceWith({ innings: 1, over: 1, bucket: '6-10' })
  expect(await screen.findByText(/Accepted/)).toBeVisible()
  expect(sockets).toHaveLength(1)
  act(() => window.dispatchEvent(new Event('offline')))
  expect(screen.getByText(/Offline · Predictions paused/)).toBeVisible()
})

test('an idle tab clears the account after 24 hours without another network call', async () => {
  vi.useFakeTimers()
  try {
    const request = vi.fn().mockResolvedValueOnce(session())
    setup(request)
    fireEvent.click(signIn())
    fireEvent.change(field('Email'), { target: { value: email } })
    fireEvent.change(field('Password'), { target: { value: password } })
    await act(async () => { fireEvent.submit(field('Password').form) })
    expect(signOut()).toBeVisible()
    act(() => vi.advanceTimersByTime(24 * 60 * 60 * 1000))
    expect(signIn()).toBeVisible()
    expect(screen.getByRole('alert')).toHaveTextContent(/Session expired/)
    expect(request).toHaveBeenCalledOnce()
  } finally {
    vi.useRealTimers()
  }
})
