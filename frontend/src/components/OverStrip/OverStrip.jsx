import { describe } from '../../services/match.js'
import styles from './OverStrip.module.css'

function marker(ball) {
  switch (ball.outcome) {
    case 'WIDE': return 'Wd'
    case 'NO_BALL': return ball.batRuns ? `Nb+${ball.batRuns}` : 'Nb'
    case 'WICKET': return 'W'
    case 'RUNS': return ball.batRuns
    default: return '?'
  }
}

export default function OverStrip({ deliveries = [], over, inningsEnded, highlight }) {
  let legal = 0
  const slots = []
  for (const ball of deliveries) {
    const position = ball.extras ? `Before ball ${legal + 1}` : `Ball ${++legal}`
    slots.push(
      <li key={`${ball.matchId}-${ball.seq}`} aria-label={`${position}: ${describe(ball)}`}>
        <span data-outcome={marker(ball)} className={ball.seq === highlight?.seq ? styles.new : undefined}>
          {marker(ball)}
        </span>
      </li>
    )
  }
  if (!inningsEnded) {
    for (let i = legal + 1; i <= 6; i++) {
      slots.push(<li key={i} aria-label={`Ball ${i}: pending`}><span aria-hidden="true">–</span></li>)
    }
  }
  const runs = deliveries.reduce((total, ball) => total + ball.batRuns + ball.extras, 0)
  return (
    <section className={styles.over} aria-labelledby="over-title">
      <h2 id="over-title">{over ? `Over ${over}` : 'Current over'}</h2>
      <ol className={styles.crease} aria-label="Current over deliveries">{slots}</ol>
      {over && <strong>{runs} {runs === 1 ? 'run' : 'runs'}</strong>}
    </section>
  )
}
