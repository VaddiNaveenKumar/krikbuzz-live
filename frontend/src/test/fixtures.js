export const kites = { id: 'kites', name: 'Kochi Kites' }
export const waves = { id: 'waves', name: 'Vizag Waves' }

export function empty(lastSeq = 0, target = null, game = 1) {
  const innings = target ? 2 : 1
  return {
    id: 'demo', lastSeq, game, innings, inningsId: `game-${game}-${innings}`,
    battingTeam: target ? waves : kites, bowlingTeam: target ? kites : waves,
    target, oversLimit: 5, over: 1, currentOver: [], completedOver: false,
    score: { runs: 0, wickets: 0, legalBalls: 0, overs: '0.0', runRate: '0.00' },
    inningsEnded: false, result: null,
  }
}

// Independent test scorebook. Each call returns event objects in wire order.
export function deliveries(start, outcomes) {
  const { game, innings, inningsId, battingTeam, bowlingTeam, target } = start
  let { runs, wickets, legalBalls } = start.score
  let startedOver = !start.currentOver.length || start.completedOver
  return outcomes.map((value, i) => {
    const outcome = typeof value === 'number' ? 'RUNS' : Array.isArray(value) ? 'NO_BALL' : value
    const extras = Number(outcome === 'WIDE' || outcome === 'NO_BALL')
    const batRuns = outcome === 'RUNS' ? value : outcome === 'NO_BALL' ? value[0] : 0
    const over = Math.floor(legalBalls / 6) + 1
    runs += extras + batRuns
    if (!extras) legalBalls++
    if (outcome === 'WICKET') wickets++
    const completedOver = !extras && legalBalls % 6 === 0
    const inningsEnded = wickets === 10 || legalBalls === start.oversLimit * 6 || (target != null && runs >= target)
    const result = !inningsEnded || target == null ? null :
      runs >= target ? battingTeam.id : runs === target - 1 ? 'tie' : bowlingTeam.id
    const score = { runs, wickets, legalBalls, overs: `${Math.floor(legalBalls / 6)}.${legalBalls % 6}`,
      runRate: legalBalls ? (runs * 6 / legalBalls).toFixed(2) : '0.00' }
    const ball = {
      type: 'ball', matchId: 'demo', seq: start.lastSeq + i + 1, game, innings, inningsId,
      battingTeam, bowlingTeam, target, over, startedOver, completedOver,
      strikerId: 'batter-1', bowlerId: 'bowler-7', outcome, batRuns, extras, recordedAtMs: null,
      score, inningsEnded, result,
    }
    startedOver = completedOver
    return ball
  })
}

export function snapshot(balls) {
  const tail = balls.at(-1)
  return { ...tail, id: 'demo', lastSeq: tail.seq, oversLimit: 5,
    currentOver: balls.filter(ball => ball.inningsId === tail.inningsId && ball.over === tail.over) }
}
