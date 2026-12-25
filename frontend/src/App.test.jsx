import { StrictMode } from 'react'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { expect, test, vi } from 'vitest'
import App from './App.jsx'
import Header from './components/Header/Header.jsx'
import headerStyles from './components/Header/Header.module.css'

test.each([
  ['Live', 'available'],
  ['Connecting…', 'checking'],
  ['Reconnecting', 'checking'],
  ['Catching up', 'checking'],
  ['Offline', 'unavailable'],
  ['Server unavailable', 'unavailable'],
])('%s sets the visible tone and accessible name independently of Retry and health', (label, tone) => {
  const { rerender } = render(<Header status={label} health="available" retryable />)
  const status = screen.getByRole('status', { name: label })
  expect(status).toHaveTextContent(label)
  expect(status).toHaveClass(headerStyles[tone])
  expect(status).not.toHaveAttribute('title')
  rerender(<Header status={label} health="unavailable" retryable={false} />)
  expect(status).toHaveAccessibleName(label)
  expect(status).toHaveClass(headerStyles[tone])
})

function mockMatches(request) {
  vi.stubGlobal('fetch', vi.fn((url, options) => url === '/api/health'
    ? Promise.resolve(Response.json({ status: 'ok' })) : request(url, options)))
}

test('a healthy API with no demo shows the waiting state', async () => {
  const request = Promise.withResolvers()
  const fetchMatches = vi.fn().mockReturnValue(request.promise)
  mockMatches(fetchMatches)
  render(<StrictMode><App /></StrictMode>)

  expect(screen.getByRole('banner')).toHaveTextContent('Krikbuzz Live')
  expect(screen.getByRole('status')).toHaveTextContent('Connecting…')
  expect(screen.queryByRole('button', { name: 'Retry' })).not.toBeInTheDocument()
  expect(screen.getByRole('main')).toHaveTextContent('Loading match…')
  await waitFor(() => expect(fetchMatches).toHaveBeenCalledTimes(1))
  expect(fetch).toHaveBeenCalledWith('/api/health', expect.objectContaining({ method: 'GET' }))

  request.resolve(Response.json({ matches: [{ id: 'other' }] }))
  await screen.findByText('Waiting for demo')
  expect(document.body).toHaveFocus()
  const centre = within(screen.getByRole('main'))
  expect(centre.queryByText(/^live$/i)).not.toBeInTheDocument()
  expect(centre.getByRole('heading', { level: 1 })).toHaveTextContent('Waiting for match data')
  expect(centre.getByText(/Deliveries will appear/)).toBeVisible()
  expect(centre.getAllByRole('listitem', { name: /pending/ })).toHaveLength(6)
})

test.each([
  ['HTTP 500', () => Response.json({ status: 'ok' }, { status: 500 })],
  ['network failure', () => { throw new TypeError('Network failure') }],
  ['invalid JSON', () => new Response('{', { headers: { 'Content-Type': 'application/json' } })],
  ['wrong media type', () => new Response('{"status":"ok"}')],
  ['unexpected status', () => Response.json({ status: 'OK' })],
  ['extra field', () => Response.json({ status: 'ok', other: true })],
  ['null body', () => Response.json(null)],
])('%s leaves the scoreboard usable and offers retry', async (_, respond) => {
  vi.stubGlobal('fetch', vi.fn(async () => respond()))
  render(<App />)
  expect(await screen.findByText('Server unavailable')).toBeVisible()
  expect(screen.getByRole('button', { name: 'Retry' })).toBeEnabled()
  expect(screen.getByText('Unable to load match')).toBeVisible()
  const status = screen.getByRole('status', { name: 'Server unavailable' })
  expect(await within(status).findByTitle('API health check · unavailable')).toHaveAttribute('aria-hidden', 'true')
})

test('keyboard retry starts a fresh check and preserves focus while waiting for a demo', async () => {
  const user = userEvent.setup()
  const retry = Promise.withResolvers()
  const fetchMatches = vi.fn()
    .mockRejectedValueOnce(new TypeError('Offline'))
    .mockReturnValueOnce(retry.promise)
  mockMatches(fetchMatches)
  render(<App />)
  const button = await screen.findByRole('button', { name: 'Retry' })
  expect(document.body).toHaveFocus()
  await user.tab()
  expect(button).toHaveFocus()
  await user.keyboard('{Enter}')
  expect(screen.getByRole('status')).toHaveTextContent('Connecting…')
  await waitFor(() => expect(fetchMatches).toHaveBeenCalledTimes(2))
  retry.resolve(Response.json({ matches: [] }))
  expect(await screen.findByText('Waiting for demo')).toBeVisible()
  expect(button).toHaveFocus()
})

test('a failed retry keeps focus and ignores further activations while pending', async () => {
  const user = userEvent.setup()
  const pending = Promise.withResolvers()
  const fetchMatches = vi.fn()
    .mockRejectedValueOnce(new TypeError('Offline'))
    .mockReturnValueOnce(pending.promise)
    .mockRejectedValue(new TypeError('Still offline'))
  mockMatches(fetchMatches)
  render(<App />)
  const button = await screen.findByRole('button', { name: 'Retry' })
  const status = screen.getByRole('status')
  await user.tab()
  await user.keyboard(' ')
  await waitFor(() => expect(fetchMatches).toHaveBeenCalledTimes(2))
  expect(button).toHaveFocus()
  expect(button).toHaveAttribute('aria-disabled', 'true')
  expect(status).toHaveTextContent('Connecting…')
  await user.keyboard('{Enter} ')
  await user.click(button)
  expect(fetchMatches).toHaveBeenCalledTimes(2)

  pending.reject(new TypeError('Offline'))
  await screen.findByText('Server unavailable')
  expect(button).toHaveFocus()
  expect(button).toHaveAttribute('aria-disabled', 'false')
  await user.keyboard('{Enter}')
  await screen.findByText('Server unavailable')
  expect(fetchMatches).toHaveBeenCalledTimes(3)
  expect(button).toHaveFocus()
})

test('successful recovery respects focus moved away during the request', async () => {
  const user = userEvent.setup()
  const pending = Promise.withResolvers()
  mockMatches(vi.fn()
    .mockRejectedValueOnce(new TypeError('Offline'))
    .mockReturnValueOnce(pending.promise))
  render(<><App /><button>Next</button></>)
  await user.click(await screen.findByRole('button', { name: 'Retry' }))
  await user.tab()
  expect(screen.getByRole('button', { name: 'Sign in' })).toHaveFocus()
  await user.tab()
  const next = screen.getByRole('button', { name: 'Next' })
  expect(next).toHaveFocus()
  pending.resolve(Response.json({ matches: [] }))
  await screen.findByText('Waiting for demo')
  expect(next).toHaveFocus()
})
