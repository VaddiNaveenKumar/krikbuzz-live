import { useEffect, useMemo, useRef, useState } from 'react'
import { Crosshair, Trophy } from 'lucide-react'
import { predictionRequest } from '../../services/predictionApi.js'
import styles from './Predictions.module.css'

const keyOf = target => target && `${target.occurrence}/${target.over}`
const label = target => `Game ${target.game} · Innings ${target.innings} · Over ${target.over}`

// Each new feed boundary retires the previous read. Keep the last good view during refresh.
function useRead(id, path, boundary, token, account) {
  const [snapshot, setSnapshot] = useState({})
  const [attempt, setAttempt] = useState(0)
  const active = useRef(null)
  // A return to Live must reconcile even when no over changed while offline.
  const key = useMemo(() => ({ boundary, attempt }), [boundary, attempt])

  useEffect(() => {
    if (!boundary) return
    const controller = new AbortController()
    active.current = controller
    const { signal } = controller
    predictionRequest(id, path, signal, token).then(data => {
      if (!signal.aborted) setSnapshot({ data, key })
    }).catch(error => {
      if (signal.aborted) return
      if (error.status === 401 && token) account.current.expire(token)
      else setSnapshot(old => ({ ...old, error, key }))
    })
    return () => controller.abort()
  }, [id, path, key, boundary, token, account])

  function refresh() {
    active.current?.abort()
    setAttempt(value => value + 1)
  }
  return { ...snapshot, ready: !!boundary && snapshot.key === key && !snapshot.error, refresh }
}

function Rankings({ board, user, standing }) {
  const leaders = board.data?.leaders
  const outside = standing && !leaders?.some(row => row.userId === standing.userId)
  return (
    <section className={styles.card} aria-labelledby="board-title">
      <h2 id="board-title"><Trophy aria-hidden="true" />Leaderboard</h2>
      <p>Top 20 · All games in this match</p>
      {board.error && <p>Rankings unavailable. <button onClick={board.refresh}>Retry rankings</button></p>}
      {!leaders && !board.error && <p>Loading rankings…</p>}
      {leaders?.length === 0 && <p className={styles.empty}>The first scored prediction will appear here.</p>}
      {(leaders?.length > 0 || outside) && <div className={styles.table}
        role="region" aria-label="Leaderboard standings" tabIndex={0}>
        <table>
          <thead><tr><th>Rank</th><th>Fan</th><th>Points</th></tr></thead>
          <tbody>
            {[...(leaders ?? []), ...(outside ? [standing] : [])].map(row => (
              <tr key={row.userId} className={user?.id === row.userId ? styles.own : undefined}>
                <td>{row.rank}</td>
                <td>{row.name}{user?.id === row.userId && ' (you)'}</td>
                <td>{row.points}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>}
    </section>
  )
}

function Panel({ match, status, openingSynced, session, account, board }) {
  const live = status === 'Live'
  const admin = session?.user.role === 'admin'
  const token = admin ? null : session?.token
  const start = match.currentOver[0]?.seq ?? 0
  const closed = match.inningsEnded || match.completedOver
  const boundary = `${status}/${match.inningsId}/${start}/${closed}/${openingSynced}`
  const read = useRead(match.id, token ? 'predictions' : 'prediction-target',
    status === 'Offline' || status === 'Catching up' ? null : boundary, token, account)
  const [choice, setChoice] = useState(null)
  const [sendingKey, setSendingKey] = useState(null)
  const [receipt, setReceipt] = useState(null)
  const [notice, setNotice] = useState(null)
  const sending = useRef(null)

  const target = token ? read.data?.target : read.data
  const current = keyOf(target)
  const pending = sendingKey !== null && sendingKey === current
  useEffect(() => () => {
    sending.current?.abort()
    sending.current = null
  }, [current])

  const picks = read.data?.pending ?? []
  const accepted = picks.find(p => keyOf(p) === current) ?? (receipt && keyOf(receipt) === current ? receipt : null)
  const selected = accepted?.bucket ?? (choice?.key === current ? choice?.bucket : null)
  const opening = openingSynced && status === 'Connecting…' && match.lastSeq === 0
    && !match.inningsEnded && match.currentOver.length === 0 && read.ready && target?.seq === 0
    && target.game === match.game && target.innings === match.innings && target.over === 1
  const enabled = (live || !!opening) && read.ready && !pending && !accepted && !admin && !!target
  const canSubmit = enabled && selected && token
  // Tie an uncertain result to the attempted bucket. A later authenticated read
  // can confirm it, or show a different pick that won a race with this tab.
  let message = notice?.key === current ? notice?.message : null
  if (notice?.key === current && notice?.uncertainBucket && accepted) {
    message = accepted.bucket === notice.uncertainBucket ? null : 'A different pick was saved for this over.'
  }

  async function submit() {
    if (!canSubmit || sending.current) return
    const controller = new AbortController()
    sending.current = controller
    setSendingKey(current)
    setNotice(null)
    try {
      const saved = await predictionRequest(match.id, 'predictions', controller.signal, token,
        { ...target, bucket: selected })
      if (!controller.signal.aborted) setReceipt(saved)
    } catch (error) {
      if (controller.signal.aborted) return
      if (error.status === 401) account.current.expire(token)
      else if (error.status === 403) setNotice({ key: current, message: 'Only fans can predict.' })
      else if (error.status === 409) {
        setChoice(null)
        setNotice({ key: current, message: error.code === 'duplicate_pick'
          ? 'Already entered in another tab.' : 'Window closed. Check the new over.' })
      } else setNotice({ key: current, uncertainBucket: selected,
        message: 'Could not confirm. Check your pick before trying again.' })
    } finally {
      if (!controller.signal.aborted) {
        sending.current = null
        setSendingKey(null)
        read.refresh()
      }
    }
  }

  return (
    <div className={styles.panels}>
      <section className={styles.card} aria-labelledby="pick-title">
        <h2 id="pick-title"><Crosshair aria-hidden="true" />Predict the next over</h2>
        <p className={styles.target}>{target ? label(target) : 'Checking the next over…'}</p>
        <div className={styles.options} role="group" aria-label="Predicted runs including extras">
          {['0-5', '6-10', '11+'].map(bucket => (
            <button key={bucket} type="button" aria-pressed={selected === bucket}
              aria-disabled={!enabled || !token}
              onClick={() => {
                if (enabled && token) {
                  setChoice({ key: current, bucket })
                  setNotice(null)
                }
              }}>{bucket}</button>
          ))}
        </div>
        <p>Runs including extras · 10 points for exact, 3 for adjacent</p>
        {!session ? <button className={styles.action} onClick={() => account.current.signIn()}>Sign in to predict</button>
          : admin ? <p>Only fan accounts can predict.</p>
          : <button className={styles.action} aria-disabled={!canSubmit} onClick={submit}>
            {pending ? 'Submitting…' : accepted ? `Accepted · ${accepted.bucket} runs` : 'Submit prediction'}
          </button>}
        {!live && <p>{status} · {opening ? 'First over open' : 'Predictions paused'}</p>}
        {read.error && (live || openingSynced) && <p>{read.error.status === 403 ? 'Permission denied.' : 'Pick unavailable.'}
          {' '}<button onClick={read.refresh}>Retry prediction</button></p>}
        <div aria-live="polite" aria-atomic="true" className={styles.results}>
          {message && <p>{message}</p>}
          {picks.filter(p => keyOf(p) !== current).map(p => (
            <p key={keyOf(p)}>Locked · {label(p)} · {p.bucket} runs · Awaiting result</p>
          ))}
          {read.data?.latest?.map(p => <p key={keyOf(p)}>
            {label(p)} · Pick {p.bucket} · {p.status === 'void' ? 'Void · Over never started'
              : `${p.runs} runs · +${p.points} points`}
          </p>)}
        </div>
      </section>
      <Rankings board={board} user={session?.user} standing={read.data?.standing} />
    </div>
  )
}

export default function Predictions(props) {
  const { match, status, session } = props
  const finished = match.over - (match.completedOver || match.inningsEnded ? 0 : 1)
  const boundary = `${status}/${match.inningsId}/${finished}/${session?.generation}`
  const board = useRead(match.id, 'leaderboard', status === 'Offline' || status === 'Catching up' ? null : boundary)
  return <Panel key={session?.generation ?? 'guest'} {...props} board={board} />
}
