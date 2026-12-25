import { Component, createRef } from 'react'
import { ArrowUp, Radio } from 'lucide-react'
import wickets from '../../assets/wickets.svg'
import { describe, resultText } from '../../services/match.js'
import styles from './MatchFeed.module.css'

function Delivery({ ball, incoming, divider }) {
  const { outcome, batRuns, extras, score } = ball
  const tone = outcome === 'WICKET' ? 'wicket' : batRuns >= 4 ? 'boundary' : 'ordinary'
  return (
    <li data-seq={ball.seq} className={incoming ? styles.incoming : undefined}>
      {divider && <h3>Game {ball.game} · Innings {ball.innings} · {ball.battingTeam.name}</h3>}
      <div className={styles.row}>
        <span className={styles.time}>{score.overs}</span>
        <span className={styles[tone]} aria-hidden="true">
          {outcome === 'WICKET' ? 'W' : extras ? `+${batRuns + extras}` : batRuns}
        </span>
        <div>
          <b>{describe(ball)}</b>
          <p>Over {ball.over} · #{ball.seq}{ball.inningsEnded && ` · ${resultText(ball)}`}</p>
        </div>
        <strong>{score.runs}/{score.wickets}</strong>
      </div>
    </li>
  )
}

// Preserve a reader's position before React inserts new rows or trims the tail.
export default class MatchFeed extends Component {
  list = createRef()

  getSnapshotBeforeUpdate() {
    const list = this.list.current
    if (!list || list.scrollTop === 0) return null
    const anchor = [...list.children].find(row => row.offsetTop + row.offsetHeight > list.scrollTop)
    return anchor ? { anchor, offset: anchor.offsetTop - list.scrollTop } : null
  }

  componentDidUpdate(_, __, snapshot) {
    const list = this.list.current
    if (list && snapshot?.anchor.isConnected) list.scrollTop = snapshot.anchor.offsetTop - snapshot.offset
  }

  render() {
    const { updates = [], highlight } = this.props
    return (
      <section aria-labelledby="feed-title">
        <div className={styles.heading}>
          <h2 id="feed-title"><Radio aria-hidden="true" /> Ball-by-ball updates</h2>
          {updates.length > 0 && (
            <button type="button" onClick={() => { this.list.current.scrollTop = 0 }}>
              <ArrowUp size={16} aria-hidden="true" /> Latest
            </button>
          )}
        </div>
        {updates.length ? (
          <ol className={styles.feed} ref={this.list} tabIndex={0} aria-label="Recent deliveries, newest first">
            {updates.map((ball, index) => (
              <Delivery key={`${ball.matchId}-${ball.seq}`} ball={ball}
                incoming={highlight?.seq === ball.seq}
                divider={updates[index - 1]?.inningsId !== ball.inningsId} />
            ))}
          </ol>
        ) : (
          <div className={styles.empty}>
            <img src={wickets} alt="" width="144" height="92" />
            <p>Deliveries will appear here when play begins.</p>
          </div>
        )}
      </section>
    )
  }
}
