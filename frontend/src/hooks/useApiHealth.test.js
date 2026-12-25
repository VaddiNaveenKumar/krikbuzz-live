import { act, renderHook, waitFor } from '@testing-library/react'
import { expect, test, vi } from 'vitest'
import { useApiHealth } from './useApiHealth.js'

test('unmount aborts a pending fetch', async () => {
  const fetchHealth = vi.fn(() => new Promise(() => {}))
  vi.stubGlobal('fetch', fetchHealth)
  const { unmount } = renderHook(useApiHealth)
  await waitFor(() => expect(fetchHealth).toHaveBeenCalledOnce())
  const { signal } = fetchHealth.mock.calls[0][1]
  expect(signal.aborted).toBe(false)
  unmount()
  expect(signal.aborted).toBe(true)
})

test('even a late success from an aborted request cannot replace a newer failure', async () => {
  const first = Promise.withResolvers()
  const fetchHealth = vi.fn()
    .mockReturnValueOnce(first.promise)
    .mockRejectedValueOnce(new TypeError('Offline'))
  vi.stubGlobal('fetch', fetchHealth)
  const { result } = renderHook(useApiHealth)
  await waitFor(() => expect(fetchHealth).toHaveBeenCalledOnce())
  act(() => result.current.retry())
  await waitFor(() => expect(result.current.status).toBe('unavailable'))
  expect(fetchHealth.mock.calls[0][1].signal.aborted).toBe(true)

  await act(async () => first.resolve(Response.json({ status: 'ok' })))
  expect(result.current.status).toBe('unavailable')
})

test('a timeout ends the check and allows a retry', async () => {
  const timeout = new AbortController()
  const timer = vi.spyOn(AbortSignal, 'timeout').mockReturnValue(timeout.signal)
  vi.stubGlobal('fetch', vi.fn((_, { signal }) => new Promise((resolve, reject) => {
    signal.addEventListener('abort', () => reject(signal.reason))
  })))
  const { result } = renderHook(useApiHealth)
  await waitFor(() => expect(timer).toHaveBeenCalledWith(5000))
  timeout.abort(new DOMException('Timed out', 'TimeoutError'))
  await waitFor(() => expect(result.current.status).toBe('unavailable'))
})
