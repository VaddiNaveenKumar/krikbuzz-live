import { StrictMode } from 'react'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { expect, test, vi } from 'vitest'
import App from './App.jsx'

test('the match centre stays empty while the API connects and after success', async () => {
  const request = Promise.withResolvers()
  const fetchHealth = vi.fn().mockReturnValue(request.promise)
  vi.stubGlobal('fetch', fetchHealth)
  render(<StrictMode><App /></StrictMode>)

  expect(screen.getByRole('banner')).toHaveTextContent('Krikbuzz Live')
  expect(screen.getByRole('status')).toHaveTextContent('Connecting…')
  expect(screen.queryByRole('button', { name: 'Retry' })).not.toBeInTheDocument()
  expect(screen.getByRole('main')).toHaveTextContent('Waiting for match data')
  await waitFor(() => expect(fetchHealth).toHaveBeenCalledTimes(1))
  expect(fetchHealth).toHaveBeenCalledWith('/api/health', expect.objectContaining({ method: 'GET' }))

  request.resolve(Response.json({ status: 'ok' }))
  await screen.findByText('API connected')
  expect(document.body).toHaveFocus()
  const centre = within(screen.getByRole('main'))
  expect(centre.queryByText(/live/i)).not.toBeInTheDocument()
  expect(centre.getByRole('heading', { level: 1 })).toHaveTextContent('Waiting for match data')
  expect(centre.getByText(/Commentary will appear/)).toBeVisible()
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
  expect(screen.getByText('Waiting for match data')).toBeVisible()
})

test('keyboard retry starts a fresh check and restores availability', async () => {
  const user = userEvent.setup()
  const retry = Promise.withResolvers()
  const fetchHealth = vi.fn()
    .mockRejectedValueOnce(new TypeError('Offline'))
    .mockReturnValueOnce(retry.promise)
  vi.stubGlobal('fetch', fetchHealth)
  render(<App />)
  const button = await screen.findByRole('button', { name: 'Retry' })
  expect(document.body).toHaveFocus()
  await user.tab()
  expect(button).toHaveFocus()
  await user.keyboard('{Enter}')
  expect(screen.getByRole('status')).toHaveTextContent('Connecting…')
  await waitFor(() => expect(fetchHealth).toHaveBeenCalledTimes(2))
  retry.resolve(Response.json({ status: 'ok' }))
  expect(await screen.findByText('API connected')).toBeVisible()
  expect(button).not.toBeInTheDocument()
  expect(screen.getByRole('status')).toHaveFocus()
})

test('a failed retry keeps focus and ignores further activations while pending', async () => {
  const user = userEvent.setup()
  const pending = Promise.withResolvers()
  const fetchHealth = vi.fn()
    .mockRejectedValueOnce(new TypeError('Offline'))
    .mockReturnValueOnce(pending.promise)
    .mockRejectedValue(new TypeError('Still offline'))
  vi.stubGlobal('fetch', fetchHealth)
  render(<App />)
  const button = await screen.findByRole('button', { name: 'Retry' })
  const status = screen.getByRole('status')
  await user.tab()
  await user.keyboard(' ')
  await waitFor(() => expect(fetchHealth).toHaveBeenCalledTimes(2))
  expect(button).toHaveFocus()
  expect(button).toHaveAttribute('aria-disabled', 'true')
  expect(status).toHaveTextContent('Connecting…')
  await user.keyboard('{Enter} ')
  await user.click(button)
  expect(fetchHealth).toHaveBeenCalledTimes(2)

  pending.reject(new TypeError('Offline'))
  await screen.findByText('Server unavailable')
  expect(button).toHaveFocus()
  expect(button).toHaveAttribute('aria-disabled', 'false')
  await user.keyboard('{Enter}')
  await screen.findByText('Server unavailable')
  expect(fetchHealth).toHaveBeenCalledTimes(3)
  expect(button).toHaveFocus()
})

test('successful recovery respects focus moved away during the request', async () => {
  const user = userEvent.setup()
  const pending = Promise.withResolvers()
  vi.stubGlobal('fetch', vi.fn()
    .mockRejectedValueOnce(new TypeError('Offline'))
    .mockReturnValueOnce(pending.promise))
  render(<><App /><button>Next</button></>)
  await user.click(await screen.findByRole('button', { name: 'Retry' }))
  await user.tab()
  const next = screen.getByRole('button', { name: 'Next' })
  expect(next).toHaveFocus()
  pending.resolve(Response.json({ status: 'ok' }))
  await screen.findByText('API connected')
  expect(next).toHaveFocus()
})
