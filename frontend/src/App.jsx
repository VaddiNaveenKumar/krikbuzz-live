import Header from './components/Header/Header.jsx'
import Scoreboard from './components/Scoreboard/Scoreboard.jsx'
import MatchFeed from './components/MatchFeed/MatchFeed.jsx'
import { useLiveMatch } from './hooks/useLiveMatch.js'
import { describe, resultText } from './services/match.js'
import styles from './App.module.css'

export default function App() {
  const { match, rows, lastResult, highlight, ...connection } = useLiveMatch()
  return (
    <>
      <Header {...connection} />
      <main className={styles.centre}>
        <Scoreboard match={match} status={connection.status} highlight={highlight} lastResult={lastResult} />
        <span className="sr-only" aria-live="polite" aria-atomic="true">
          {highlight && `${highlight.score.overs} overs. ${describe(highlight)}. ${highlight.score.runs} for ${highlight.score.wickets}. ${highlight.inningsEnded ? resultText(highlight) : ''}`}
        </span>
        <MatchFeed updates={rows} highlight={highlight} />
      </main>
    </>
  )
}
