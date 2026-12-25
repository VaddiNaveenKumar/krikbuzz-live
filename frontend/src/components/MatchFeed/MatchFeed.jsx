import { Radio } from 'lucide-react'
import wickets from '../../assets/wickets.svg'
import styles from './MatchFeed.module.css'

export default function MatchFeed({ updates = [] }) {
  return (
    <section aria-labelledby="feed-title">
      <h2 id="feed-title" className={styles.title}>
        <Radio aria-hidden="true" /> Ball-by-ball updates
      </h2>
      {updates.length ? (
        <ol className={styles.feed}>
          {updates.map(update => (
            <li key={update.id}>
              <strong>{update.ball}</strong>
              <div>
                <b>{update.outcome} · {update.runs} {update.runs === 1 ? 'run' : 'runs'}</b>
                <p>{update.commentary}</p>
              </div>
              <strong>{update.score}</strong>
            </li>
          ))}
        </ol>
      ) : (
        <div className={styles.empty}>
          <img src={wickets} alt="" width="144" height="92" />
          <p>Commentary will appear here when the match begins.</p>
        </div>
      )}
    </section>
  )
}
