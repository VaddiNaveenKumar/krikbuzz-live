package com.krikbuzz.live.scoring;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

import org.junit.jupiter.api.Test;

import static com.krikbuzz.live.scoring.Delivery.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class ReplayTest {

	private static final Innings FIRST = new Innings("demo", "first", 0, 2, OptionalInt.empty());
	private static final List<Delivery> EVENTS = List.of(
			new Delivery("demo", "first", 1, "A", "X", WIDE, 0),
			new Delivery("demo", "first", 2, "A", "X", NO_BALL, 4),
			new Delivery("demo", "first", 3, "A", "X", RUNS, 1),
			new Delivery("demo", "first", 4, "B", "X", RUNS, 0),
			new Delivery("demo", "first", 5, "B", "X", RUNS, 2),
			new Delivery("demo", "first", 6, "B", "X", WICKET, 0),
			new Delivery("demo", "first", 7, "C", "X", RUNS, 6),
			new Delivery("demo", "first", 8, "C", "X", RUNS, 0),
			new Delivery("demo", "first", 9, "A", "Y", RUNS, 4));

	@Test
	void fixtureAAndReplayFromCheckpoint() {
		record Expected(int runs, int wickets, int legal, String overs, String rate, int over, int overRuns) {}
		List<Expected> expected = List.of(
				new Expected(1, 0, 0, "0.0", "0.00", 1, 1),
				new Expected(6, 0, 0, "0.0", "0.00", 1, 6),
				new Expected(7, 0, 1, "0.1", "42.00", 1, 7),
				new Expected(7, 0, 2, "0.2", "21.00", 1, 7),
				new Expected(9, 0, 3, "0.3", "18.00", 1, 9),
				new Expected(9, 1, 4, "0.4", "13.50", 1, 9),
				new Expected(15, 1, 5, "0.5", "18.00", 1, 15),
				new Expected(15, 1, 6, "1.0", "15.00", 1, 15),
				new Expected(19, 1, 7, "1.1", "16.29", 2, 4));

		Score start = Score.start(FIRST);
		List<Score> snapshots = new ArrayList<>();
		Score score = start;
		for (int i = 0; i < EVENTS.size(); i++) {
			score = score.apply(EVENTS.get(i));
			snapshots.add(score);
			Expected row = expected.get(i);
			Score.Over over = score.latestOver().orElseThrow();
			assertEquals(i + 1, score.seq());
			assertEquals(row.runs(), score.runs());
			assertEquals(row.wickets(), score.wickets());
			assertEquals(row.legal(), score.legalBalls());
			assertEquals(row.overs(), score.overs());
			assertEquals(row.rate(), score.runRate());
			assertEquals(row.over(), over.number());
			assertEquals(row.overRuns(), over.runs());
			assertEquals(i == 0 || i == 8, score.startedOver());
			assertEquals(i == 7, score.completedOver());
			assertFalse(score.ended());
			int bat = score.batterRuns().values().stream().mapToInt(Integer::intValue).sum();
			assertEquals(row.runs(), bat + score.wides() + score.noBalls());
		}

		assertTrue(snapshots.get(7).activeOver().isEmpty());
		assertEquals(List.of(new Score.Over(1, EVENTS.subList(0, 8))), score.completedOvers());
		assertEquals(List.of(EVENTS.getLast()), score.activeOver().orElseThrow().deliveries());
		assertEquals(Map.of("A", 9, "B", 2, "C", 6), score.batterRuns());
		assertEquals("A", score.batterRuns().entrySet().stream()
				.max(Map.Entry.comparingByValue()).orElseThrow().getKey());
		assertEquals(1, score.wides());
		assertEquals(1, score.noBalls());
		assertEquals(2, score.extras());
		assertEquals(score, start.replay(EVENTS));
		assertEquals(score, snapshots.get(3).replay(EVENTS.subList(4, 9)));
		assertEquals(7, snapshots.get(3).runs());
		assertEquals(4, snapshots.get(3).activeOver().orElseThrow().deliveries().size());
	}

	@Test
	void newInningsKeepsOnlyMatchCursor() {
		Score first = Score.start(FIRST).replay(EVENTS);
		Score second = Score.start(new Innings("demo", "second", first.seq(), 1, OptionalInt.of(20)));
		assertEquals(9, second.seq());
		assertEquals(0, second.runs());
		assertEquals(0, second.wickets());
		assertEquals(0, second.legalBalls());
		assertTrue(second.batterRuns().isEmpty());
		assertTrue(second.latestOver().isEmpty());
		assertFalse(second.startedOver());
		assertFalse(second.completedOver());
		Score next = second.apply(new Delivery("demo", "second", 10, "D", "Z", RUNS, 3));
		assertEquals(10, next.seq());
		assertEquals(1, next.latestOver().orElseThrow().number());
		assertEquals(Map.of("D", 3), next.batterRuns());
		assertEquals(19, first.runs());
	}

	@Test
	void badSequenceOrStreamCannotChangeSnapshot() {
		Score saved = Score.start(FIRST).replay(EVENTS.subList(0, 2));
		for (Delivery invalid : List.of(EVENTS.get(1), EVENTS.get(0), EVENTS.get(3),
				new Delivery("other", "first", 3, "A", "X", RUNS, 1),
				new Delivery("demo", "second", 3, "A", "X", RUNS, 1))) {
			assertThrows(IllegalArgumentException.class, () -> saved.apply(invalid));
		}
		assertThrows(IllegalArgumentException.class, () -> saved.replay(List.of(EVENTS.get(2), EVENTS.get(4))));
		assertThrows(UnsupportedOperationException.class, () -> saved.batterRuns().clear());
		assertThrows(UnsupportedOperationException.class, () -> saved.activeOver().orElseThrow().deliveries().clear());
		Score full = saved.replay(EVENTS.subList(2, 9));
		assertThrows(UnsupportedOperationException.class, () -> full.completedOvers().clear());
		assertEquals(2, saved.seq());
		assertEquals(Map.of("A", 4), saved.batterRuns());
		assertEquals(EVENTS.subList(0, 2), saved.activeOver().orElseThrow().deliveries());
	}

	@Test
	void matchCursorCanExceedIntRange() {
		Score start = Score.start(new Innings("demo", "first", 3_000_000_000L, 1, OptionalInt.empty()));
		Score next = start.apply(new Delivery("demo", "first", 3_000_000_001L, "A", "X", WIDE, 0));
		assertEquals(3_000_000_001L, next.seq());
	}
}
