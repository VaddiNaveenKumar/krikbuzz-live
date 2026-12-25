const count = value => Number.isSafeInteger(value) && value >= 0
const positive = value => count(value) && value > 0
const text = value => typeof value === 'string' && value.trim().length > 0
const team = value => text(value?.id) && text(value.name)

function validState(value) {
  const { game, innings, inningsId, battingTeam, bowlingTeam, target, score,
    over, completedOver, inningsEnded, result } = value
  return positive(game) && [1, 2].includes(innings) && text(inningsId) &&
    team(battingTeam) && team(bowlingTeam) && (target === null || positive(target)) &&
    positive(over) && typeof completedOver === 'boolean' && typeof inningsEnded === 'boolean' &&
    (result === null || (inningsEnded && ['tie', battingTeam.id, bowlingTeam.id].includes(result))) &&
    count(score?.runs) && count(score.wickets) && score.wickets <= 10 && count(score.legalBalls) &&
    score.overs === `${Math.floor(score.legalBalls / 6)}.${score.legalBalls % 6}` &&
    typeof score.runRate === 'string' && /^\d+\.\d{2}$/.test(score.runRate) &&
    Number.isFinite(Number(score.runRate))
}

export function isBall(ball) {
  return ball?.type === 'ball' && ball.matchId === 'demo' && positive(ball.seq) &&
    validState(ball) && typeof ball.startedOver === 'boolean' &&
    (ball.strikerId == null || text(ball.strikerId)) && (ball.bowlerId == null || text(ball.bowlerId)) &&
    (ball.recordedAtMs == null || count(ball.recordedAtMs)) &&
    ['RUNS', 'WICKET', 'WIDE', 'NO_BALL'].includes(ball.outcome) &&
    [0, 1, 2, 3, 4, 6].includes(ball.batRuns) &&
    (['RUNS', 'NO_BALL'].includes(ball.outcome) || ball.batRuns === 0) &&
    ball.extras === Number(['WIDE', 'NO_BALL'].includes(ball.outcome))
}

export function readDemo(data) {
  if (!Array.isArray(data?.matches)) throw new Error('Invalid matches')
  const match = data.matches.find(item => item?.id === 'demo')
  if (!match) return null
  const { lastSeq, currentOver, oversLimit } = match
  if (!count(lastSeq) || !validState(match) || (oversLimit != null && !positive(oversLimit)) ||
    !Array.isArray(currentOver) || !currentOver.every((ball, index) =>
      isBall(ball) && ball.seq === lastSeq - currentOver.length + 1 + index &&
      ball.inningsId === match.inningsId && ball.over === match.over)) {
    throw new Error('Invalid demo')
  }
  return match
}

const limit = 30

export function install(match) {
  const rows = match.currentOver.slice(-limit).reverse()
  return { match, rows, lastResult: rows.find(ball => ball.result) }
}

// Only fill holes in the original snapshot window. Never write to the match.
export function addHistory(state, balls, through) {
  const unique = new Map(state.rows.map(ball => [ball.seq, ball]))
  for (const ball of balls) {
    if (isBall(ball) && ball.seq <= through && !unique.has(ball.seq)) unique.set(ball.seq, ball)
  }
  const rows = [...unique.values()].sort((a, b) => b.seq - a.seq).slice(0, limit)
  return { ...state, rows, lastResult: state.lastResult ?? rows.find(ball => ball.result) }
}

export function applyBall(state, ball) {
  const { match, rows, lastResult } = state
  if (!isBall(ball) || ball.seq <= match.lastSeq) return state
  if (ball.seq !== match.lastSeq + 1) return null

  const newInnings = match.inningsId !== ball.inningsId
  const currentOver = newInnings || ball.startedOver || match.over !== ball.over
    ? [ball] : [...match.currentOver, ball]
  // Only snapshots expose the limit. Newly opened DemoSimulator innings use five overs.
  const oversLimit = newInnings ? 5 : match.oversLimit
  return {
    match: { ...ball, id: match.id, lastSeq: ball.seq, currentOver, oversLimit },
    rows: [ball, ...rows.slice(0, limit - 1)],
    lastResult: ball.result ? ball : lastResult,
  }
}

export function resultText(value) {
  if (value.result === 'tie') return 'Match tied'
  const winner = [value.battingTeam, value.bowlingTeam].find(team => team.id === value.result)
  return winner ? `${winner.name} won` : 'Innings complete'
}

export function describe(ball) {
  switch (ball.outcome) {
    case 'WICKET': return 'Wicket'
    case 'WIDE': return 'Wide · 1 extra'
    case 'NO_BALL': return `No-ball · 1 extra + ${ball.batRuns} off the bat`
    case 'RUNS': return ['Dot ball', 'One run', 'Two runs', 'Three runs', 'Four', null, 'Six'][ball.batRuns]
    default: return 'Unknown outcome'
  }
}
