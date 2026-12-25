package com.krikbuzz.live.persistence;

import java.util.OptionalInt;

import com.krikbuzz.live.persistence.DemoSimulator.Outcome;
import com.krikbuzz.live.scoring.Delivery;
import com.krikbuzz.live.scoring.Innings;
import com.krikbuzz.live.scoring.Score;
import org.junit.jupiter.api.Test;

import static com.krikbuzz.live.scoring.Delivery.Kind.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DemoSimulatorTest {
	private Score score = Score.start(new Innings("demo", "game-1-1", 0, 5, OptionalInt.empty()));

	private Delivery play(Delivery.Kind kind, int runs) {
		var play = DemoSimulator.nextPlay(score, Feed.Round.of(1), new Outcome(kind, runs));
		var ball = new Delivery("demo", "game-1-1", score.seq() + 1, play.striker(), play.bowler(),
				play.outcome().kind(), play.outcome().runs());
		score = score.apply(ball);
		return ball;
	}

	@Test
	void oddRunsWicketAndFreeHitThroughWide() {
		assertEquals("kites-1", play(NO_BALL, 1).strikerId());
		assertEquals("kites-2", play(WIDE, 0).strikerId());
		assertEquals(RUNS, play(WICKET, 0).kind());
		assertEquals("kites-2", play(WICKET, 0).strikerId());
		assertEquals("kites-3", play(RUNS, 3).strikerId());
		assertEquals("kites-1", play(RUNS, 2).strikerId());
		assertEquals(1, score.wickets());
	}

	@Test
	void thirdConsecutiveExtraBecomesLegalAndOverEndSwapsBattersAndBowler() {
		play(WIDE, 0);
		assertTrue(score.startedOver());
		play(NO_BALL, 0);
		assertTrue(play(WIDE, 0).legal());
		for (int i = 0; i < 5; i++) {
			assertEquals("waves-7", play(RUNS, 0).bowlerId());
		}
		assertTrue(score.completedOver());
		var next = play(WIDE, 0);
		assertEquals("kites-2", next.strikerId());
		assertEquals("waves-8", next.bowlerId());
		assertEquals(6, score.legalBalls());
		assertTrue(score.startedOver());
	}

	@Test
	void failedTickUsesRecoveredStateAndRetriesBoundaryWithoutAnEmptyTick() {
		for (int i = 0; i < 30; i++) {
			play(RUNS, 1);
		}
		var repository = mock(MatchRepository.class);
		var matches = mock(MatchService.class);
		var cursor = new MatchRepository.Cursor("game-1-1", 30);
		when(repository.ordinal("demo", "game-1-1")).thenReturn(1L);
		when(repository.cursor("demo", true)).thenReturn(cursor);
		when(matches.rebuild("demo", cursor)).thenReturn(score);
		var chase = Score.start(new Innings("demo", "game-1-2", 30, 5, OptionalInt.of(31)));
		when(matches.openNext("demo", "game-1-1", "game-1-2", 5, OptionalInt.of(31))).thenReturn(chase);
		var first = chase.apply(new Delivery("demo", "game-1-2", 31, "waves-1", "kites-7", RUNS, 4));
		when(matches.append("demo", "game-1-2", "waves-1", "kites-7", RUNS, 4))
				.thenThrow(new IllegalStateException()).thenReturn(first);
		var demo = new DemoSimulator(repository, matches);
		var draw = new Outcome(RUNS, 4);
		assertThrows(IllegalStateException.class, () -> demo.tick(draw));
		assertEquals(first, demo.tick(draw));
		verify(matches, times(2)).rebuild("demo", cursor);
	}

	@Test
	void chaseAndTieReturnStableResultsAndNextCycleRestoresOpeningTeams() {
		var chase = Feed.Round.of(2);
		assertNull(chase.result(false, 12, 11));
		assertEquals("tie", chase.result(true, 12, 11));
		assertEquals("waves", chase.result(true, 12, 13));
		assertEquals("kites", chase.result(true, 12, 10));
		assertEquals(2, Feed.Round.of(3).game());
		assertEquals("kites", Feed.Round.of(3).battingTeam().id());
	}
}
