package com.krikbuzz.live.scoring;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static com.krikbuzz.live.scoring.Delivery.Kind.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class ScoreTest {

	private static Score start(int overs, OptionalInt target) {
		return Score.start(new Innings("demo", "first", 0, overs, target));
	}

	private static Delivery ball(long seq, Delivery.Kind kind, int runs) {
		return new Delivery("demo", "first", seq, "A", "X", kind, runs);
	}

	private static Score play(Score before, Delivery delivery) {
		Score next = before.apply(delivery);
		int credited = next.batterRuns().values().stream().mapToInt(Integer::intValue).sum();
		assertEquals(credited + next.wides() + next.noBalls(), next.runs());
		assertEquals(delivery.seq(), next.seq());
		return next;
	}

	private static Stream<Arguments> fullOvers() {
		return Stream.of(
				arguments(List.of(ball(1, RUNS, 0), ball(2, RUNS, 0), ball(3, RUNS, 0),
						ball(4, RUNS, 0), ball(5, RUNS, 0), ball(6, RUNS, 0)), 0),
				arguments(List.of(ball(1, RUNS, 0), ball(2, RUNS, 0), ball(3, RUNS, 0),
						ball(4, RUNS, 0), ball(5, RUNS, 0), ball(6, WIDE, 0),
						ball(7, NO_BALL, 0), ball(8, RUNS, 4)), 6),
				arguments(List.of(ball(1, WIDE, 0), ball(2, WIDE, 0), ball(3, WIDE, 0),
						ball(4, WIDE, 0), ball(5, WIDE, 0), ball(6, WIDE, 0),
						ball(7, RUNS, 0), ball(8, RUNS, 0), ball(9, RUNS, 0),
						ball(10, RUNS, 0), ball(11, RUNS, 0), ball(12, RUNS, 0)), 6));
	}

	@ParameterizedTest
	@MethodSource("fullOvers")
	void oneOverLimitKeepsAllEvents(List<Delivery> events, int runs) {
		Score score = start(1, OptionalInt.empty());
		for (Delivery event : events) {
			score = play(score, event);
			assertEquals(event.seq() == 1, score.startedOver());
			assertEquals(event.seq() == events.size(), score.completedOver());
			assertEquals(event.seq() == events.size(), score.ended());
		}
		assertEquals(6, score.legalBalls());
		assertEquals("1.0", score.overs());
		assertEquals(runs, score.runs());
		assertEquals(runs, score.completedOvers().getFirst().runs());
		assertEquals(events, score.completedOvers().getFirst().deliveries());
		assertTrue(score.activeOver().isEmpty());
		assertFalse(score.targetReached());
		assertClosed(score);
	}

	@ParameterizedTest
	@CsvSource({"1,WIDE,0,1,0", "5,NO_BALL,4,5,0", "3,RUNS,6,6,1"})
	void firstDeliveryWinsInFull(int target, Delivery.Kind kind, int bat, int runs, int legal) {
		Score win = play(start(1, OptionalInt.of(target)), ball(1, kind, bat));
		assertEquals(runs, win.runs());
		assertEquals(bat, win.batterRuns().get("A"));
		assertEquals(legal, win.legalBalls());
		assertTrue(win.targetReached());
		assertTrue(win.startedOver());
		assertFalse(win.completedOver());
		assertTrue(win.completedOvers().isEmpty());
		assertClosed(win);
	}

	@Test
	void wideAfterSixLegalBallsStartsOnlyTheNextOver() {
		Score score = start(2, OptionalInt.empty());
		for (int seq = 1; seq <= 6; seq++) {
			score = play(score, ball(seq, RUNS, 0));
		}
		Score next = play(score, ball(7, WIDE, 0));
		assertEquals("1.0", next.overs());
		assertEquals("1.00", next.runRate());
		assertEquals(2, next.latestOver().orElseThrow().number());
		assertTrue(next.startedOver());
		assertFalse(next.completedOver());
		assertEquals(score.completedOvers(), next.completedOvers());
		assertFalse(next.ended());
	}

	@Test
	void winningOnLastBallAlsoCompletesOver() {
		Score score = start(1, OptionalInt.of(4));
		for (int seq = 1; seq <= 5; seq++) {
			score = play(score, ball(seq, RUNS, 0));
		}
		Score win = play(score, ball(6, RUNS, 4));
		assertTrue(win.targetReached());
		assertTrue(win.completedOver());
		assertEquals(1, win.completedOvers().size());
		assertEquals(4, win.completedOvers().getFirst().runs());
		assertTrue(win.activeOver().isEmpty());
		assertClosed(win);
	}

	@Test
	void allOutKeepsPartialOver() {
		Score score = start(2, OptionalInt.empty());
		for (int seq = 1; seq <= 10; seq++) {
			assertFalse(score.ended());
			score = play(score, new Delivery("demo", "first", seq, "P" + seq, "X", WICKET, 0));
		}
		assertEquals(10, score.wickets());
		assertEquals("1.4", score.overs());
		assertEquals(1, score.completedOvers().size());
		assertEquals(4, score.activeOver().orElseThrow().deliveries().size());
		assertFalse(score.completedOver());
		assertClosed(score);
	}

	private static void assertClosed(Score score) {
		assertTrue(score.ended());
		long lastSeq = score.seq();
		int runs = score.runs();
		assertThrows(IllegalStateException.class, () -> score.apply(ball(lastSeq + 1, RUNS, 6)));
		assertEquals(lastSeq, score.seq());
		assertEquals(runs, score.runs());
	}

	@Test
	void noBallProtectsNextLegalDeliveryThroughExtras() {
		Score first = play(start(2, OptionalInt.empty()), ball(1, NO_BALL, 0));
		assertThrows(IllegalArgumentException.class, () -> first.apply(ball(2, WICKET, 0)));
		Score second = play(first, ball(2, NO_BALL, 6));
		Score third = play(second, ball(3, WIDE, 0));
		assertThrows(IllegalArgumentException.class, () -> third.apply(ball(4, WICKET, 0)));
		assertEquals(0, third.legalBalls());
		assertEquals(9, third.runs());
		Score fourth = play(third, ball(4, RUNS, 3));
		assertEquals(1, play(fourth, ball(5, WICKET, 0)).wickets());
	}

	@Test
	void roundsExactHalfUpOnlyAtDisplay() {
		Score score = start(3, OptionalInt.empty());
		score = play(score, ball(1, RUNS, 3));
		for (int seq = 2; seq <= 16; seq++) {
			score = play(score, ball(seq, RUNS, 0));
		}
		assertEquals("1.13", score.runRate()); // 18 / 16 = 1.125
		assertEquals(2, score.completedOvers().size());
		assertEquals(2, score.completedOvers().getLast().number());
	}

	@ParameterizedTest
	@CsvSource({"RUNS,-1", "RUNS,5", "RUNS,7", "WICKET,1", "WIDE,4", "NO_BALL,5", "NO_BALL,-1"})
	void rejectsUnsupportedOutcomes(Delivery.Kind kind, int runs) {
		assertThrows(IllegalArgumentException.class, () -> ball(1, kind, runs));
	}

	@ParameterizedTest
	@ValueSource(ints = {0, -1})
	void requiresPositiveLimitsTargetsAndEventNumbers(int invalid) {
		assertThrows(IllegalArgumentException.class, () -> start(invalid, OptionalInt.empty()));
		assertThrows(IllegalArgumentException.class, () -> start(1, OptionalInt.of(invalid)));
		assertThrows(IllegalArgumentException.class, () -> ball(invalid, RUNS, 0));
	}

	@ParameterizedTest
	@CsvSource({"-1,0,0,0,0", "0,1,0,0,0", "0,0,-1,0,0", "0,0,0,-1,0", "0,0,0,0,-1",
			"1,0,0,0,0", "6,0,0,0,0", "7,0,0,0,0"})
	void rejectsImpossibleSnapshots(int legal, int wickets, int wides, int noBalls, int runs) {
		var innings = new Innings("demo", "first", 0, 1, OptionalInt.empty());
		assertThrows(IllegalArgumentException.class, () -> new Score(innings, legal, wickets, wides, noBalls,
				false, Map.of("A", runs), List.of(), Optional.empty()));
	}

	@Test
	void rejectsUnexplainedFreeHitAndWrongActiveOver() {
		var innings = new Innings("demo", "first", 0, 2, OptionalInt.empty());
		assertThrows(IllegalArgumentException.class, () -> new Score(innings, 0, 0, 0, 0,
				true, Map.of(), List.of(), Optional.empty()));
		var wrong = new Score.Over(2, List.of(ball(1, WIDE, 0)));
		assertThrows(IllegalArgumentException.class, () -> new Score(innings, 0, 0, 1, 0,
				false, Map.of("A", 0), List.of(), Optional.of(wrong)));
	}

	@Test
	void rejectsMissingIdentitiesAndInvalidStart() {
		assertThrows(IllegalArgumentException.class, () -> new Innings(" ", "first", 0, 1, OptionalInt.empty()));
		assertThrows(IllegalArgumentException.class, () -> new Innings("demo", "", 0, 1, OptionalInt.empty()));
		assertThrows(IllegalArgumentException.class, () -> new Innings("demo", "first", -1, 1, OptionalInt.empty()));
		assertThrows(IllegalArgumentException.class, () -> new Delivery("demo", "first", 1, "", "X", RUNS, 0));
		assertThrows(IllegalArgumentException.class, () -> new Delivery("demo", "first", 1, "A", " ", RUNS, 0));
		assertThrows(NullPointerException.class, () -> ball(1, null, 0));
	}
}
