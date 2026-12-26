import { useCallback, useEffect, useImperativeHandle, useLayoutEffect, useRef, useState } from 'react'
import { UserRound, X } from 'lucide-react'
import { authenticate, revoke } from '../../services/authApi.js'
import styles from './Account.module.css'

function validate({ name, email, password }) {
  if (name !== undefined && (!name || name.length > 80)) {
    return { field: 'name', message: 'Enter a display name of up to 80 characters.' }
  }
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || email.length > 254) {
    return { field: 'email', message: 'Enter a valid email address.' }
  }
  if (!password.trim() || password.length < 8 || password.length > 128) {
    return { field: 'password', message: 'Use 8 to 128 characters for your password.' }
  }
}

function AccountDialog({ finish }) {
  const dialog = useRef(null)
  const request = useRef(null)
  const [signup, setSignup] = useState(false)
  const [pending, setPending] = useState(false)
  const [error, setError] = useState(null)
  const heading = signup ? 'Create account' : 'Sign in'

  useLayoutEffect(() => {
    const modal = dialog.current
    modal.showModal()
    return () => {
      request.current?.abort()
      modal.close()
    }
  }, [])

  useLayoutEffect(() => {
    dialog.current.querySelector('input').focus()
  }, [signup])

  function describe(field) {
    return error?.field === field ? { 'aria-invalid': true, 'aria-describedby': 'account-error' } : {}
  }

  async function submit(event) {
    event.preventDefault()
    if (request.current) return
    const form = event.currentTarget
    const fields = Object.fromEntries(new FormData(form))
    fields.email = fields.email.trim()
    if (signup) fields.name = fields.name.trim()
    const invalid = validate(fields)
    if (invalid) {
      setError(invalid)
      form.elements.namedItem(invalid.field).focus()
      return
    }

    const controller = new AbortController()
    request.current = controller
    setPending(true)
    setError(null)
    form.elements.namedItem('password').value = ''
    try {
      const result = await authenticate(signup, fields, controller.signal)
      if (controller.signal.aborted) return
      if (result.session) finish(result.session)
      else {
        setError(result)
        form.elements.namedItem(result.field ?? 'password').focus()
      }
    } catch {
      if (!controller.signal.aborted) {
        setError({ message: 'Could not reach the server. Re-enter your password and try again.' })
        form.elements.namedItem('password').focus()
      }
    } finally {
      request.current = null
      if (!controller.signal.aborted) setPending(false)
    }
  }

  return (
    <dialog className={styles.modal} ref={dialog} aria-labelledby="account-title"
      onCancel={event => { event.preventDefault(); finish() }}>
      <div className={styles.top}>
        <h2 id="account-title">{heading}</h2>
        <button type="button" aria-label="Close" onClick={() => finish()}><X aria-hidden="true" /></button>
      </div>
      <form key={heading} onSubmit={submit} noValidate>
        {signup && <label>Display name
          <input name="name" autoComplete="name" required readOnly={pending} {...describe('name')} />
        </label>}
        <label>Email
          <input name="email" type="email" autoComplete="email" required readOnly={pending} {...describe('email')} />
        </label>
        <label>Password
          <input name="password" type="password" autoComplete={signup ? 'new-password' : 'current-password'}
            required readOnly={pending} {...describe('password')} />
        </label>
        {signup && <small>Use 8 to 128 characters.</small>}
        {error && <p role="alert" id="account-error">{error.message}</p>}
        <button className={styles.submit} type="submit" aria-disabled={pending}>
          {pending ? 'Please wait…' : heading}
        </button>
      </form>
      <button className={styles.switch} type="button" disabled={pending}
        onClick={() => {
          setError(null)
          setSignup(!signup)
        }}>
        {signup ? 'Already a fan? Sign in' : 'Create account'}
      </button>
    </dialog>
  )
}

export default function Account({ ref, onSession }) {
  const trigger = useRef(null)
  const [open, setOpen] = useState(false)
  const [session, setLocal] = useState(null)
  const setSession = useCallback(next => {
    setLocal(next)
    onSession?.(next)
  }, [onSession])
  const [notice, setNotice] = useState('')
  const generation = useRef(0)

  function signIn() {
    generation.current++
    setNotice('')
    setOpen(true)
  }

  useImperativeHandle(ref, () => ({
    signIn,
    expire(token) {
      if (token && token === session?.token) {
        setSession(null)
        setNotice('Session expired. Sign in again.')
      }
    },
  }))

  // Mirror the 24-hour session for an idle tab. The server still checks each request.
  useEffect(() => {
    if (!session) return
    const timer = setTimeout(() => {
      setSession(null)
      setNotice('Session expired. Sign in again.')
    }, Math.max(0, session.expiresAt - Date.now()))
    return () => clearTimeout(timer)
  }, [session, setSession])

  function finish(next) {
    if (next) setSession({ ...next, generation: generation.current, expiresAt: Date.now() + 24 * 60 * 60 * 1000 })
    setOpen(false)
    trigger.current.focus()
  }

  async function signOut() {
    const attempt = ++generation.current
    setSession(null)
    setNotice('')
    const status = await revoke(session.token).catch(() => 0)
    if (generation.current !== attempt) return
    if (status === 403) {
      setSession(session)
      setNotice('Permission denied. You are still signed in.')
    } else if (status === 401) {
      setNotice('Session expired. Sign in again.')
    } else if (status !== 204) {
      setNotice('Signed out here. Server sign-out could not be confirmed.')
    }
  }

  return (
    <div className={styles.account}>
      {session && <span>{session.user.name}</span>}
      <button type="button" ref={trigger} className={styles.trigger}
        onClick={session ? signOut : signIn}>
        <UserRound size={16} aria-hidden="true" />{session ? 'Sign out' : 'Sign in'}
      </button>
      {notice && <p role="alert">{notice}</p>}
      {open && <AccountDialog finish={finish} />}
    </div>
  )
}
