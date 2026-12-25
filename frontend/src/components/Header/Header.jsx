import { useEffect, useRef } from 'react'
import { RefreshCw } from 'lucide-react'
import { useApiHealth } from '../../hooks/useApiHealth.js'
import styles from './Header.module.css'

const labels = {
  checking: 'Connecting…',
  available: 'API connected',
  unavailable: 'Server unavailable',
}

export default function Header() {
  const { status, retry, retrying } = useApiHealth()
  const statusRef = useRef(null)
  const retryFocused = useRef(false)

  useEffect(() => {
    if (status === 'available' && retryFocused.current) {
      statusRef.current.focus()
    }
  }, [status])

  return (
    <header className={styles.header}>
      <div className={styles.inner}>
        <div className={styles.brand}>
          <img src="/favicon.svg" alt="" width="44" height="40" />
          <span>Krikbuzz <em>Live</em></span>
        </div>
        <div className={styles.connection}>
          <span
            ref={statusRef}
            tabIndex={-1}
            role="status"
            aria-live="polite"
            className={styles[status]}
          >
            <span key={status} className={styles.dot} aria-hidden="true" />
            {labels[status]}
          </span>
          {(status === 'unavailable' || retrying) && (
            <button
              type="button"
              aria-disabled={retrying}
              onClick={retrying ? undefined : retry}
              onFocus={() => { retryFocused.current = true }}
              onBlur={() => { retryFocused.current = false }}
            >
              <RefreshCw size={15} aria-hidden="true" /> Retry
            </button>
          )}
        </div>
      </div>
    </header>
  )
}
