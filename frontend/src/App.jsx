import Header from './components/Header/Header.jsx'
import Scoreboard from './components/Scoreboard/Scoreboard.jsx'
import MatchFeed from './components/MatchFeed/MatchFeed.jsx'
import styles from './App.module.css'

export default function App() {
  return (
    <>
      <Header />
      <main className={styles.centre}>
        <Scoreboard />
        <MatchFeed />
      </main>
    </>
  )
}
