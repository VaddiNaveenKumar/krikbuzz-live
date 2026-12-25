import styles from './OverStrip.module.css'

const labels = {
  0: 'Dot ball', 1: 'One run', 2: 'Two runs', 3: 'Three runs',
  4: 'Four', 6: 'Six', W: 'Wicket', Wd: 'Wide', Nb: 'No-ball',
}

export default function OverStrip({ deliveries = [] }) {
  const balls = []
  const extras = []
  for (const outcome of deliveries) {
    if (balls.length === 6) break
    if (outcome === 'Wd' || outcome === 'Nb') {
      extras.push({ outcome, before: balls.length + 1 })
    } else {
      balls.push(outcome)
    }
  }

  return (
    <section className={styles.over} aria-labelledby="over-title">
      <h2 id="over-title">Current over</h2>
      <ol className={styles.crease} aria-label="Legal deliveries">
        {Array.from({ length: 6 }, (_, index) => {
          const outcome = balls[index]
          return (
            <li key={index} aria-label={`Ball ${index + 1}: ${labels[outcome] ?? 'pending'}`}>
              <span key={outcome} data-outcome={outcome} aria-hidden={outcome == null}>
                {outcome ?? '–'}
              </span>
            </li>
          )
        })}
      </ol>
      {extras.length > 0 && (
        <ul className={styles.extras} aria-label="Extras">
          {extras.map(({ outcome, before }, index) => (
            <li key={index}>{labels[outcome]} before ball {before}</li>
          ))}
        </ul>
      )}
    </section>
  )
}
