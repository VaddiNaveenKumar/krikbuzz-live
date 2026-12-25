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
  render(<Scoreboard match={{ runs: 0, wickets: 0, overs: 0, runRate: 0 }} />)
  const stats = screen.getAllByRole('definition')
  expect(stats.map(stat => stat.textContent)).toEqual(['0/0', '0', '0'])
  for (const stat of stats) {
    expect(stat.querySelector('[aria-hidden="true"]')).toBeNull()
  }
})

test('a missing wicket count leaves the supplied run total accessible', () => {
  render(<Scoreboard match={{ runs: 12 }} />)
  const score = screen.getByText('Score').nextElementSibling
  expect(score).toHaveTextContent('12/')
  expect(within(score).getByText('–')).toHaveAttribute('aria-hidden', 'true')
  expect(within(score).getByText('Not available')).toBeInTheDocument()
})

test('renders a supplied chase and six legal deliveries, keeping extras separate', () => {
  const match = {
    battingTeam: 'Team A', bowlingTeam: 'Team B', status: 'Second innings',
    runs: 120, wickets: 3, overs: '15.0', runRate: '8.00', target: 160,
    requiredRunRate: '8.00', deliveries: [0, 'Wd', 'Nb', 1, 2, 4, 6, 'W'],
  }
  render(<Scoreboard match={match} />)
  expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Team A')
  expect(screen.getByText(/vs Team B/)).toHaveTextContent('Second innings')
  expect(screen.getByText('Score').nextElementSibling).toHaveTextContent('120/3')
  expect(screen.getByText('Overs').nextElementSibling).toHaveTextContent('15.0')
  expect(screen.getByText('Target').nextElementSibling).toHaveTextContent('160')
  expect(screen.getByText('Required rate').nextElementSibling).toHaveTextContent('8.00')
  const crease = within(screen.getByRole('list', { name: 'Legal deliveries' }))
  expect(crease.getAllByRole('listitem').map(item => item.textContent))
    .toEqual(['0', '1', '2', '4', '6', 'W'])
  expect(crease.getByLabelText('Ball 6: Wicket')).toBeVisible()
  expect(screen.getByText('Wide before ball 2')).toBeVisible()
  expect(screen.getByText('No-ball before ball 2')).toBeVisible()
})

test('repeated extras leave pending positions open', () => {
  render(<OverStrip deliveries={['Wd', 'Wd', 3, 'Nb']} />)
  expect(screen.getAllByText('Wide before ball 1')).toHaveLength(2)
  expect(screen.getByText('No-ball before ball 2')).toBeVisible()
  expect(screen.getByLabelText('Ball 1: Three runs')).toHaveTextContent('3')
  expect(screen.getAllByRole('listitem', { name: /pending/ })).toHaveLength(5)
})

test('a feed entry shows the supplied outcome, commentary and score', () => {
  render(<MatchFeed updates={[{
    id: 'event-1', ball: '2.3', outcome: 'Wicket', runs: 0,
    commentary: 'Caught at point.', score: '18/1',
  }]} />)
  const entry = screen.getByRole('listitem')
  expect(entry).toHaveTextContent('2.3')
  expect(entry).toHaveTextContent('Wicket · 0 runs')
  expect(entry).toHaveTextContent('Caught at point.')
  expect(entry).toHaveTextContent('18/1')
})
