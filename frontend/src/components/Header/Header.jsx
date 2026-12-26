import { useEffect, useRef } from 'react'
import { RefreshCw } from 'lucide-react'
import Account from '../Account/Account.jsx'
import styles from './Header.module.css'

export default function Header({ status, retry, busy, retryable, health, account, onSession }) {
  const statusRef = useRef(null)
  const retryFocused = useRef(false)
  const failed = status === 'Offline' || status === 'Server unavailable'
  const tone = status === 'Live' ? 'available' : failed ? 'unavailable' : 'checking'

  useEffect(() => {
    if (!retryable && retryFocused.current) {
      statusRef.current.focus()
      retryFocused.current = false
    }
  }, [retryable])

  return (
    <header className={styles.header}>
      <div className={styles.inner}>
        <div className={styles.brand}>
          <img src="/favicon.svg" alt="" width="44" height="40" />
          <span>Krikbuzz <em>Live</em></span>
        </div>
        <div className={styles.connection}>
          <span ref={statusRef} tabIndex={-1} role="status" aria-live="polite"
            aria-label={status} className={styles[tone]}>
            <span className={styles.dot} aria-hidden="true" title={`API health check · ${health}`} />
            {status}
          </span>
          {retryable && (
            <button
              type="button" aria-disabled={busy}
              onClick={busy ? undefined : retry}
              onFocus={() => { retryFocused.current = true }}
              onBlur={() => { retryFocused.current = false }}
            >
              <RefreshCw size={15} aria-hidden="true" /> Retry
            </button>
          )}
        </div>
        <Account ref={account} onSession={onSession} />
      </div>
    </header>
  )
}
