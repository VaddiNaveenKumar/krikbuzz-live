import OverStrip from '../OverStrip/OverStrip.jsx'
import styles from './Scoreboard.module.css'

function Placeholder({ children = '–' }) {
  return (
    <>
      <span aria-hidden="true">{children}</span>
      <span className={styles.visuallyHidden}>Not available</span>
    </>
  )
}

export default function Scoreboard({ match }) {
  const slash = <span className={styles.slash}>/</span>

  return (
    <section className={styles.board} aria-labelledby="match-title">
      <div className={styles.scene}>
        <div className={styles.copy}>
          <p className={styles.kicker}>Match centre</p>
          <h1 id="match-title">
            {match ? match.battingTeam : 'Waiting for match data'}
          </h1>
          <p className={styles.details}>
            {match
              ? `vs ${match.bowlingTeam} · ${match.status}`
              : 'The scorecard will appear when a match is available.'}
          </p>
          <dl className={styles.stats}>
            <div>
              <dt>Score</dt>
              <dd className={styles.score} key={match && `${match.runs}/${match.wickets}`}>
                {match?.runs == null && match?.wickets == null ? (
                  <Placeholder>–{slash}–</Placeholder>
                ) : (
                  <>
                    {match.runs ?? <Placeholder />}
                    {slash}
                    {match.wickets ?? <Placeholder />}
                  </>
                )}
              </dd>
            </div>
            <div><dt>Overs</dt><dd>{match?.overs ?? <Placeholder />}</dd></div>
            <div><dt>Run rate</dt><dd>{match?.runRate ?? <Placeholder />}</dd></div>
            {match?.target != null && (
              <div><dt>Target</dt><dd>{match.target}</dd></div>
            )}
            {match?.requiredRunRate != null && (
              <div><dt>Required rate</dt><dd>{match.requiredRunRate}</dd></div>
            )}
          </dl>
        </div>
      </div>
      <OverStrip deliveries={match?.deliveries} />
    </section>
  )
}
