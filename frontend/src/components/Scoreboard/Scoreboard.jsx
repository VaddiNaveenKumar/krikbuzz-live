import OverStrip from '../OverStrip/OverStrip.jsx'
import { resultText } from '../../services/match.js'
import styles from './Scoreboard.module.css'

function Placeholder({ children = '–' }) {
  return (
    <>
      <span aria-hidden="true">{children}</span>
      <span className="sr-only">Not available</span>
    </>
  )
}

function Chase({ match }) {
  if (match.inningsEnded) return <p className={styles.summary}>{resultText(match)}</p>
  if (match.target == null) return null
  const needed = Math.max(0, match.target - match.score.runs)
  const remaining = match.oversLimit == null ? null :
    Math.max(0, match.oversLimit * 6 - match.score.legalBalls)

  return (
    <p className={styles.summary}>
      <span>Target <b>{match.target}</b></span>
      <span>Need <b>{needed}</b>{remaining != null && <> from <b>{remaining}</b> {remaining === 1 ? 'ball' : 'balls'}</>}</span>
      {remaining > 0 && needed > 0 && <span>Required rate <b>{(needed * 6 / remaining).toFixed(2)}</b></span>}
    </p>
  )
}

function emptyHeading(status) {
  if (status === 'Connecting…') return 'Loading match…'
  if (status === 'Server unavailable' || status === 'Offline') return 'Unable to load match'
  return 'Waiting for match data'
}

export default function Scoreboard({ match, status, highlight, lastResult }) {
  const slash = <span className={styles.slash}>/</span>
  const score = match?.score
  const latest = match?.currentOver?.at(-1)
  return (
    <section className={styles.board} aria-labelledby="match-title" data-seq={match?.lastSeq}>
      <div className={styles.scene}>
        <div className={styles.copy}>
          <p className={styles.kicker}>
            Simulated demo{match && <span>Game {match.game} · Innings {match.innings}</span>}
          </p>
          <h1 id="match-title">{match?.battingTeam?.name ?? emptyHeading(status)}</h1>
          <p className={styles.details}>
            {match ? `Batting vs ${match.bowlingTeam?.name}` : 'The scorecard will appear when a match is available.'}
          </p>
          <dl className={styles.stats}>
            <div>
              <dt>Score</dt>
              <dd className={styles.score}>
                {score?.runs == null && score?.wickets == null ? <Placeholder>–{slash}–</Placeholder> : (
                  <span key={match.lastSeq} className={highlight ? styles.changed : undefined}>
                    {score.runs ?? <Placeholder />}{slash}{score.wickets ?? <Placeholder />}
                  </span>
                )}
              </dd>
            </div>
            <div><dt>Overs</dt><dd>{score?.overs ?? <Placeholder />}</dd></div>
            <div><dt>Run rate</dt><dd>{score?.runRate ?? <Placeholder />}</dd></div>
          </dl>
          {match && <Chase match={match} />}
          {match && status !== 'Live' && <p className={styles.stale}>Last known score · awaiting updates</p>}
        </div>
      </div>
      <OverStrip deliveries={match?.currentOver} over={match?.over}
        inningsEnded={match?.inningsEnded} highlight={highlight} />
      {(latest?.strikerId || latest?.bowlerId) && (
        <p className={styles.players}>
          <strong>Last ball</strong>
          {latest.strikerId && <span>Striker ID <b>{latest.strikerId}</b></span>}
          {latest.bowlerId && <span>Bowler ID <b>{latest.bowlerId}</b></span>}
        </p>
      )}
      {lastResult && lastResult.game !== match?.game && (
        <p className={styles.result}>Last result · Game {lastResult.game} · <b>{resultText(lastResult)}</b></p>
      )}
    </section>
  )
}
