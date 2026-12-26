import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, expect, test, vi } from 'vitest'
import { deliveries, empty, snapshot } from '../../test/fixtures.js'
import Predictions from './Predictions.jsx'

const target = { occurrence: 1, innings: 1, game: 1, over: 1, seq: 0 }
const accepted = { ...target, bucket: '6-10', status: 'pending' }
const fan = { user: { id: 7, role: 'fan' }, token: crypto.randomUUID(), generation: 1 }
const account = { current: { expire: vi.fn(), signIn: vi.fn() } }
const button = name => screen.getByRole('button', { name })
const submit = () => button('Submit prediction')
let state, read, post, board, props
function view() {
  return <Predictions {...props} />
}

beforeEach(() => {
  props = { status: 'Live', match: empty(), session: fan, account }
  state = { target, pending: [], latest: [] }
  read = vi.fn(() => Response.json(state))
  post = vi.fn(() => Response.json(accepted))
  board = vi.fn(() => Response.json({ leaders: [] }))
  vi.stubGlobal('fetch', vi.fn(async (path, options) => {
    if (path.endsWith('leaderboard')) {
      expect(options.headers.Authorization).toBeUndefined()
      return board()
    }
    if (path.endsWith('prediction-target')) return Response.json(target)
    if (options.method === 'POST') return post(options)
    return read()
  }))
})

async function choose() {
  await screen.findByText('Game 1 · Innings 1 · Over 1')
  const user = userEvent.setup()
  button('6-10').focus()
  await user.keyboard(' ')
  expect(button('6-10')).toHaveAttribute('aria-pressed', 'true')
}

test('guest opens the account dialog and sends no bearer', async () => {
  props.session = null
  render(view())
  await screen.findByText(/Game 1/)
  fireEvent.click(button('Sign in to predict'))
  expect(account.current.signIn).toHaveBeenCalledOnce()
  for (const [, options] of fetch.mock.calls) expect(options.headers.Authorization).toBeUndefined()
})

test('delayed POST sends only the contract, blocks a second tap and keeps focus', async () => {
  const save = Promise.withResolvers()
  post.mockReturnValueOnce(save.promise)
  render(view())
  await choose()
  const action = submit()
  action.focus()
  fireEvent.click(action)
  fireEvent.click(button('Submitting…'))
  expect(post).toHaveBeenCalledOnce()
  const options = post.mock.calls[0][0]
  expect(JSON.parse(options.body)).toEqual({ innings: 1, over: 1, bucket: '6-10' })
  expect(options.headers['X-Expected-Occurrence']).toBe('1')
  expect(options.headers.Authorization).toBe(`Bearer ${fan.token}`)
  await act(async () => save.resolve(Response.json(accepted)))
  expect(button(/Accepted/)).toHaveFocus()
  expect(button('11+')).toHaveAttribute('aria-disabled', 'true')
})

test('late read cannot undo a newer response, offline and catch-up require reconciliation', async () => {
  const slow = Promise.withResolvers()
  read.mockReturnValueOnce(slow.promise)
  const page = render(view())
  for (const status of ['Offline', 'Catching up', 'Live']) {
    props.status = status
    page.rerender(view())
    expect(submit()).toHaveAttribute('aria-disabled', 'true')
  }
  await choose()
  fireEvent.click(submit())
  await screen.findByText(/Accepted/)
  await act(async () => slow.resolve(Response.json(state)))
  expect(button(/Accepted/)).toBeVisible()
  expect(post).toHaveBeenCalledOnce()
})

test.each([{ seq: 1 }, { game: 2 }, { over: 2 }, { innings: 2 }])(
  'a synchronized empty socket still rejects mismatched server targets %o', async mismatch => {
    props.status = 'Connecting…'
    props.openingSynced = true
    state.target = { ...target, ...mismatch }
    render(view())
    await screen.findByText(/Game .*Over/)
    fireEvent.click(button('6-10'))
    fireEvent.click(submit())
    expect(submit()).toHaveAttribute('aria-disabled', 'true')
    expect(post).not.toHaveBeenCalled()
  })

test('a conflicting tab recovers the original receipt', async () => {
  post.mockReturnValueOnce(Response.json({ error: 'duplicate_pick' }, { status: 409 }))
  render(view())
  await choose()
  state.pending = [{ ...accepted, bucket: '11+' }]
  fireEvent.click(submit())
  expect(await screen.findByText(/another tab/)).toBeVisible()
  expect(await screen.findByText(/Accepted · 11/)).toBeVisible()
})

test.each(['Connecting…', 'Reconnecting', 'Catching up', 'Offline', 'Waiting for demo', 'Server unavailable'])(
  '%s keeps the header wording while paused', async status => {
    const page = render(view())
    await choose()
    props.status = status
    page.rerender(view())
    expect(screen.getByText(`${status} · Predictions paused`)).toBeVisible()
    expect(submit()).toHaveAttribute('aria-disabled', 'true')
    fireEvent.click(submit())
    expect(post).not.toHaveBeenCalled()
  })

test.each(['6-10', '11+'])('a lost response reconciles the stored %s pick', async bucket => {
  post.mockRejectedValueOnce(new TypeError())
  render(view())
  await choose()
  const next = Promise.withResolvers()
  read.mockReturnValueOnce(next.promise)
  fireEvent.click(submit())
  await screen.findByText(/Could not confirm/)
  await act(async () => next.resolve(Response.json({ ...state, pending: [{ ...accepted, bucket }] })))
  expect(button(/Accepted/)).toHaveTextContent(bucket)
  expect(screen.queryByText(/Could not confirm/)).toBeNull()
  expect(!!screen.queryByText(/different pick/i)).toBe(bucket !== accepted.bucket)
  expect(post).toHaveBeenCalledOnce()
})

test('a failed read keeps uncertainty until a manual read succeeds without another POST', async () => {
  post.mockRejectedValueOnce(new TypeError())
  const page = render(view())
  await choose()
  read.mockRejectedValueOnce(new TypeError())
  fireEvent.click(submit())
  await screen.findByText('Retry prediction')
  expect(screen.getByText(/Could not confirm/)).toBeVisible()
  expect(submit()).toHaveAttribute('aria-disabled', 'true')
  props.status = 'Offline'
  page.rerender(view())
  expect(screen.getByText(/Offline · Predictions paused/)).toBeVisible()
  expect(screen.getByText(/Could not confirm/)).toBeVisible()
  read.mockRejectedValueOnce(new TypeError())
  props.status = 'Live'
  page.rerender(view())
  await act(async () => {})
  state.pending = [accepted]
  fireEvent.click(button('Retry prediction'))
  await screen.findByText(/Accepted/)
  expect(screen.queryByText(/Could not confirm/)).toBeNull()
  expect(post).toHaveBeenCalledOnce()
})

test('a permission error survives reconciliation', async () => {
  post.mockReturnValueOnce(new Response(null, { status: 403 }))
  render(view())
  await choose()
  state.pending = [accepted]
  fireEvent.click(submit())
  await screen.findByText(/Accepted/)
  expect(screen.getByText('Only fans can predict.')).toBeVisible()
})

test('a late lost response cannot mark another occurrence uncertain', async () => {
  const save = Promise.withResolvers()
  post.mockReturnValueOnce(save.promise)
  const page = render(view())
  await choose()
  fireEvent.click(submit())
  props.match = snapshot(deliveries(empty(0, 1), ['WIDE']))
  state.target = { ...target, occurrence: 3, game: 2, seq: 1 }
  page.rerender(view())
  await screen.findByText('Game 2 · Innings 1 · Over 1')
  await act(async () => save.reject(new TypeError()))
  expect(screen.queryByText(/Could not confirm/)).toBeNull()
  expect(button('6-10')).toHaveAttribute('aria-pressed', 'false')
  expect(post).toHaveBeenCalledOnce()
})

test('a delayed reconciliation cannot disclose another account’s pick', async () => {
  post.mockRejectedValueOnce(new TypeError())
  const page = render(view())
  await choose()
  const slow = Promise.withResolvers()
  read.mockReturnValueOnce(slow.promise)
  fireEvent.click(submit())
  await screen.findByText(/Could not confirm/)
  props.session = { ...fan, user: { id: 8, role: 'fan' }, generation: 2, token: crypto.randomUUID() }
  page.rerender(view())
  await act(async () => slow.resolve(Response.json({ ...state, pending: [accepted] })))
  expect(screen.queryByText(/Accepted|Could not confirm/)).toBeNull()
  expect(post).toHaveBeenCalledOnce()
})

test('the keyboard-accessible rankings include the fan below twenty leaders', async () => {
  const leaders = Array.from({ length: 20 }, (_, i) => ({
    rank: i + 1, userId: i + 10, name: i === 2 ? 'X'.repeat(80) : 'Same name', points: 20 - i,
  }))
  board.mockReturnValueOnce(Response.json({ leaders }))
  state.standing = { rank: 21, userId: fan.user.id, name: 'Fan', points: 0 }
  render(view())
  await screen.findByText('Fan (you)')
  const scroll = screen.getByRole('region', { name: 'Leaderboard standings' })
  submit().focus()
  await userEvent.setup().tab()
  expect(scroll).toHaveFocus()
  expect(screen.getAllByRole('row')).toHaveLength(22)
  expect(screen.getAllByText('Same name')).toHaveLength(19)
  expect(screen.getByText('X'.repeat(80))).toBeVisible()
  expect(screen.getAllByRole('row').at(-1)).toHaveTextContent('21Fan (you)0')
})

test.each([1, 2])('prior final over offers the next first over after innings %i', async innings => {
  props.match = snapshot(deliveries(empty(0, innings === 1 ? null : 80), Array(25).fill(1)))
  state.target = { game: innings, innings: 3 - innings, occurrence: innings + 1, over: 1, seq: 25 }
  post.mockImplementation(() => Response.json({ ...accepted, ...state.target }))
  render(view())
  await screen.findByText(`Game ${innings} · Innings ${3 - innings} · Over 1`)
  fireEvent.click(button('6-10'))
  fireEvent.click(submit())
  await screen.findByText(/Accepted/)
  const options = post.mock.calls[0][0]
  expect(JSON.parse(options.body)).toEqual({ innings: 3 - innings, over: 1, bucket: '6-10' })
  expect(options.headers['X-Expected-Occurrence']).toBe(String(innings + 1))
})

test('opening wide locks, no per-ball ranking poll, settlement refreshes without moving focus', async () => {
  state.pending = [accepted]
  const page = render(view())
  await screen.findByText(/Accepted/)
  const balls = deliveries(empty(), ['WIDE', 1, 1, 1, 1, 1, 1])
  state.target = { ...target, over: 2 }
  for (let i = 1; i <= 6; i++) {
    props.match = snapshot(balls.slice(0, i))
    page.rerender(view())
  }
  await screen.findByText(/Awaiting result/)
  expect(board).toHaveBeenCalledOnce()
  button('11+').focus()
  fireEvent.click(button('11+'))
  state.pending = []
  state.latest = [{ ...accepted, status: 'scored', runs: 7, points: 10 }]
  board.mockReturnValueOnce(Response.json({ leaders: [{ userId: 7, name: 'Fan A', rank: 1, points: 10 }] }))
  props.match = snapshot(balls)
  page.rerender(view())
  await screen.findByText(/7 runs · \+10 points/)
  expect(await screen.findByText('Fan A (you)')).toBeVisible()
  expect(button('11+')).toHaveFocus()
  expect(button('11+')).toHaveAttribute('aria-pressed', 'true')
  expect(board).toHaveBeenCalledTimes(2)
})

test('winning wide refreshes a void and discards the selection for a new game', async () => {
  const page = render(view())
  await choose()
  props.match = snapshot(deliveries(empty(0, 1), ['WIDE']))
  state.target = { ...target, occurrence: 3, game: 2 }
  state.latest = [{ ...accepted, status: 'void' }]
  page.rerender(view())
  expect(await screen.findByText(/Void/)).toBeVisible()
  expect(button('6-10')).toHaveAttribute('aria-pressed', 'false')
  expect(board).toHaveBeenCalledTimes(2)
  expect(post).not.toHaveBeenCalled()
})

test('a switched account never sees a previous in-flight submission', async () => {
  const save = Promise.withResolvers()
  post.mockReturnValueOnce(save.promise)
  const page = render(view())
  await choose()
  fireEvent.click(submit())
  props.session = { ...fan, generation: 2, token: crypto.randomUUID() }
  page.rerender(view())
  await act(async () => save.resolve(Response.json(accepted)))
  expect(screen.queryByText(/Accepted/)).toBeNull()
  expect(button('6-10')).toHaveAttribute('aria-pressed', 'false')
})

test('ranking failure and uncertain save recover independently without automatic resubmission', async () => {
  board.mockRejectedValueOnce(new TypeError())
  post.mockRejectedValueOnce(new TypeError())
  render(view())
  await choose()
  fireEvent.click(submit())
  expect(await screen.findByText(/Could not confirm/)).toBeVisible()
  fireEvent.click(button('Retry rankings'))
  await screen.findByText(/first scored/)
  expect(post).toHaveBeenCalledOnce()
})

test.each([401, 403])('private read %s only expires an unauthorized session', async status => {
  account.current.expire.mockClear()
  read.mockReturnValueOnce(new Response(null, { status }))
  render(view())
  await waitFor(() => expect(read).toHaveBeenCalledOnce())
  if (status === 401) await waitFor(() => expect(account.current.expire).toHaveBeenCalledWith(fan.token))
  else {
    await screen.findByText(/Permission denied/)
    expect(account.current.expire).not.toHaveBeenCalled()
  }
})
