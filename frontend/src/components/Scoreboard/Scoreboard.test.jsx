import { empty, deliveries, snapshot } from '../../test/fixtures.js'
import { render, screen, within } from '@testing-library/react'
import { expect, test } from 'vitest'
import Scoreboard from './Scoreboard.jsx'
import OverStrip from '../OverStrip/OverStrip.jsx'
import MatchFeed from '../MatchFeed/MatchFeed.jsx'

test('empty stats expose words instead of dashes and pending balls keep their labels', () => {
  render(<Scoreboard />)
  const stats = screen.getAllByRole('definition')
  expect(stats.map(stat => stat.querySelector('[aria-hidden="true"]').textContent))
    .toEqual(['–/–', '–', '–'])
  for (const stat of stats) {
    expect(within(stat).getByText('Not available').closest('[aria-hidden="true"]')).toBeNull()
  }
  const balls = screen.getAllByRole('listitem', { name: /pending/ })
  expect(balls).toHaveLength(6)
  for (const ball of balls) {
    expect(within(ball).getByText('–')).toHaveAttribute('aria-hidden', 'true')
  }
})

test('zero values stay accessible as real match data', () => {
  render(<Scoreboard match={empty()} />)
  const stats = screen.getAllByRole('definition')
  expect(stats.map(stat => stat.textContent)).toEqual(['0/0', '0.0', '0.00'])
  for (const stat of stats) {
    expect(stat.querySelector('[aria-hidden="true"]')).toBeNull()
  }
})

test('a missing wicket count leaves the supplied run total accessible', () => {
  render(<Scoreboard match={{ ...empty(), score: { runs: 12 } }} />)
  const score = screen.getByText('Score').nextElementSibling
  expect(score).toHaveTextContent('12/')
  expect(within(score).getByText('–')).toHaveAttribute('aria-hidden', 'true')
  expect(within(score).getByText('Not available')).toBeInTheDocument()
})

test('a chase shows six legal deliveries and interleaves both extras', () => {
  const balls = deliveries(empty(0, 55), [0, 'WIDE', [0], 1, 2, 4, 6, 'WICKET'])
  render(<Scoreboard match={snapshot(balls)} />)
  expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Vizag Waves')
  expect(screen.getByText(/vs Kochi Kites/)).toBeVisible()
  expect(screen.getByText(/Innings 2/)).toBeVisible()
  expect(screen.getByText('Score').nextElementSibling).toHaveTextContent('15/1')
  expect(screen.getByText('Overs').nextElementSibling).toHaveTextContent('1.0')
  expect(screen.getByText(/Target/)).toHaveTextContent('55')
  expect(screen.getByText(/Required rate/)).toHaveTextContent('10.00')
  const crease = within(screen.getByRole('list', { name: 'Current over deliveries' }))
  expect(crease.getAllByRole('listitem').map(item => item.textContent))
    .toEqual(['0', 'Wd', 'Nb', '1', '2', '4', '6', 'W'])
  expect(crease.getByLabelText('Ball 6: Wicket')).toBeVisible()
  expect(screen.getByLabelText(/Before ball 2: Wide/)).toBeVisible()
  expect(screen.getByLabelText(/Before ball 2: No-ball/)).toBeVisible()
})

test('repeated extras leave pending positions open', () => {
  render(<OverStrip deliveries={deliveries(empty(), ['WIDE', 'WIDE', 3, [4]])} />)
  expect(screen.getAllByLabelText(/Before ball 1: Wide/)).toHaveLength(2)
  expect(screen.getByLabelText(/Before ball 2: No-ball/)).toHaveTextContent('Nb+4')
  expect(screen.getByLabelText('Ball 1: Three runs')).toHaveTextContent('3')
  expect(screen.getAllByRole('listitem', { name: /pending/ })).toHaveLength(5)
})

test('a feed entry shows the supplied outcome, factual context and score', () => {
  const balls = deliveries(empty(), [...Array(9).fill(2), ...Array(5).fill(0), 'WICKET'])
  render(<MatchFeed updates={balls.slice(-1)} />)
  const entry = screen.getByRole('listitem')
  expect(entry).toHaveTextContent('2.3')
  expect(entry).toHaveTextContent('Wicket')
  expect(entry).toHaveTextContent('Over 3 · #15')
  expect(entry).toHaveTextContent('18/1')
})

test('long names, high scores and many extras remain complete', () => {
  const name = 'VeryLongTeamName'.repeat(6)
  const balls = deliveries({ ...empty(), battingTeam: { id: 'long', name } }, Array(21).fill([4]))
  render(<Scoreboard match={snapshot(balls)} />)
  expect(screen.getByRole('heading', { name })).toBeVisible()
  expect(screen.getByText('Score').nextElementSibling).toHaveTextContent('105/0')
  expect(screen.getAllByText('Nb+4')).toHaveLength(21)
  expect(screen.getAllByLabelText(/pending/)).toHaveLength(6)
})

test('unknown outcomes are distinct from pending deliveries', () => {
  render(<OverStrip deliveries={[{ ...deliveries(empty(), [0])[0], outcome: 'UNKNOWN' }]} />)
  expect(screen.getByLabelText('Ball 1: Unknown outcome')).toHaveTextContent('?')
})

test('no assumed limit for a snapshot with missing oversLimit', () => {
  render(<Scoreboard match={{ ...empty(0, 31), oversLimit: undefined }} />)
  expect(screen.getByText(/Need/)).toHaveTextContent('Need 31')
  expect(screen.queryByText(/Required rate/)).toBeNull()
})

test.each([
  ['winning wide at 0.0', 1, ['WIDE'], ['Wd'], 1, 1],
  ['mid-over win with both extras', 8, ['WIDE', [4], 2], ['Wd', 'Nb+4', '2'], 1, 8],
  ['mid-over all-out', null, Array(10).fill('WICKET'), ['W', 'W', 'W', 'W'], 2, 0],
  ['final legal ball win', 30, Array(30).fill(1), Array(6).fill('1'), 5, 6],
  ['completed opening innings', null, Array(30).fill(0), Array(6).fill('0'), 5, 0],
])('%s keeps the final over without pending positions', (_, target, outcomes, markers, over, runs) => {
  const match = snapshot(deliveries(empty(0, target), outcomes))
  expect(match.inningsEnded).toBe(true)
  render(<Scoreboard match={match} />)
  const region = within(screen.getByRole('region', { name: 'Over ' + over }))
  expect(region.getAllByRole('listitem').map(item => item.textContent)).toEqual(markers)
  expect(region.queryByLabelText(/pending/)).toBeNull()
  expect(region.getByText(runs + (runs === 1 ? ' run' : ' runs'))).toBeVisible()
  if (match.completedOver) expect(region.getByLabelText(/Ball 6:/)).toBeVisible()
})
