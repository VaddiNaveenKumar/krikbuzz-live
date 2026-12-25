package com.krikbuzz.live.persistence;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.krikbuzz.live.KrikbuzzLiveApplication;
import com.krikbuzz.live.PostgresTestSupport;
import com.krikbuzz.live.scoring.Delivery;
import com.krikbuzz.live.scoring.Score;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static com.krikbuzz.live.scoring.Delivery.Kind.*;
import static com.krikbuzz.live.scoring.FixtureA.EVENTS;
import static com.krikbuzz.live.scoring.FixtureA.FIRST;
import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MatchPersistenceTest extends PostgresTestSupport {

	private ConfigurableApplicationContext context;
	private MatchService matches;
	private JdbcTemplate jdbc;

	@BeforeAll
	void migrateEmptyDatabase() {
		start();
		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM matches", Integer.class));
	}

	private void start() {
		context = new SpringApplicationBuilder(KrikbuzzLiveApplication.class)
				.web(WebApplicationType.NONE)
				.initializers(app -> TestPropertyValues.of(databaseProperties()).applyTo(app))
				.run();
		matches = context.getBean(MatchService.class);
		jdbc = context.getBean(JdbcTemplate.class);
		Flyway flyway = context.getBean(Flyway.class);
		flyway.validate();
		assertEquals("1", flyway.info().current().getVersion().getVersion());
	}

	@AfterAll
	void close() {
		if (context != null) {
			context.close();
		}
	}

	private Score create(String id) {
		return matches.create(id, "first", 2, OptionalInt.empty());
	}

	private Score dot(String id) {
		return matches.append(id, "first", "A", "X", RUNS, 0);
	}

	private List<Long> sequences(String id, long since) {
		return matches.since(id, since).stream().map(Delivery::seq).toList();
	}

	@Test
	void fixtureSurvivesContextRestartAndContinues() {
		assertEquals(Score.start(FIRST), create("demo"));
		Score expected = Score.start(FIRST);
		for (Delivery event : EVENTS) {
			expected = expected.apply(event);
			assertEquals(expected, matches.append(event.matchId(), event.inningsId(), event.strikerId(),
					event.bowlerId(), event.kind(), event.batRuns()));
		}
		close();
		assertFalse(context.isActive());
		start();

		Score recovered = matches.recover("demo");
		assertEquals(expected, recovered);
		assertEquals(9, recovered.seq());
		assertEquals(19, recovered.runs());
		assertEquals(1, recovered.wickets());
		assertEquals(7, recovered.legalBalls());
		assertEquals("1.1", recovered.overs());
		assertEquals("16.29", recovered.runRate());
		assertEquals(2, recovered.extras());
		assertEquals(Map.of("A", 9, "B", 2, "C", 6), recovered.batterRuns());
		assertEquals(8, recovered.completedOvers().getFirst().deliveries().size());
		assertEquals(15, recovered.completedOvers().getFirst().runs());
		assertEquals(EVENTS, matches.since("demo", 0));
		assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L), sequences("demo", 0));
		assertEquals(List.of(5L, 6L, 7L, 8L, 9L), sequences("demo", 4));
		assertEquals(List.of(), sequences("demo", 9));
		assertEquals(List.of(), sequences("demo", 100));

		Score next = matches.append("demo", "first", "A", "Y", RUNS, 0);
		assertEquals(10, next.seq());
		assertEquals(19, next.runs());
		assertEquals(1, next.wickets());
		assertEquals("1.2", next.overs());
		assertEquals("14.25", next.runRate());
		assertEquals(next, matches.recover("demo"));
	}

	@Test
	void transitionsPreserveHistoryAndRejectStaleWrites() {
		String id = "transition";
		Score fresh = matches.create(id, "first", 1, OptionalInt.of(1));
		assertEquals(fresh, matches.recover(id));
		assertEquals(List.of(), matches.since(id, 0));
		assertThrows(IllegalStateException.class, () -> matches.openNext(id, "first", "second", 1, OptionalInt.empty()));
		assertTrue(matches.append(id, "first", "A", "X", RUNS, 4).targetReached());
		assertThrows(DuplicateKeyException.class, () -> matches.openNext(id, "first", "first", 1, OptionalInt.empty()));
		Score second = matches.openNext(id, "first", "second", 2, OptionalInt.empty());
		assertEquals(second, matches.recover(id));
		assertEquals(1, second.seq());
		assertEquals(0, second.legalBalls());
		assertTrue(second.batterRuns().isEmpty());
		assertThrows(IllegalArgumentException.class, () -> dot(id));
		Score next = matches.append(id, "second", "B", "Z", RUNS, 2);
		assertEquals(2, next.seq());
		assertEquals("0.1", next.overs());
		assertEquals(Map.of("B", 2), next.batterRuns());
		assertEquals(List.of(1L, 2L), sequences(id, 0));
		assertEquals(List.of("first", "second"), matches.since(id, 0).stream().map(Delivery::inningsId).toList());
		assertEquals(List.of(2L), sequences(id, 1));
		assertEquals(next, matches.recover(id));
	}

	@Test
	void distinguishesUnknownMatchAndInvalidCursor() {
		create("empty");
		assertThrows(NoSuchElementException.class, () -> matches.since("unknown", 0));
		assertThrows(NoSuchElementException.class, () -> matches.recover("unknown"));
		assertThrows(IllegalArgumentException.class, () -> matches.since("empty", -1));
		assertEquals(List.of(), matches.since("empty", Long.MAX_VALUE));
	}

	@Test
	void freeHitAndRejectedWritePreserveCursor() {
		String id = "protected";
		create(id);
		matches.append(id, "first", "A", "X", NO_BALL, 4);
		matches.append(id, "first", "B", "X", WIDE, 0);
		Score before = matches.recover(id);
		assertTrue(before.freeHit());
		assertThrows(IllegalArgumentException.class, () -> matches.append(id, "first", "B", "X", WICKET, 0));
		assertEquals(before, matches.recover(id));
		assertEquals(3, dot(id).seq());
		assertEquals(List.of(1L, 2L, 3L), sequences(id, 0));
	}

	@Test
	void anotherConnectionSeesOnlyCommittedDeliveries() {
		String id = "visibility";
		create(id);
		Score before = dot(id);
		var transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
		Score committed = transaction.execute(status -> {
			Score pending = dot(id);
			Score visible = CompletableFuture.supplyAsync(() -> matches.recover(id))
					.orTimeout(10, TimeUnit.SECONDS).join();
			assertEquals(before, visible);
			return pending;
		});
		assertEquals(2, committed.seq());
		assertEquals(committed, matches.recover(id));
	}

	@Test
	void outerTransactionFailureRollsBackInsertAndCursor() {
		String id = "rollback";
		Score fresh = create(id);
		var transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
		var failure = new IllegalStateException("Forced failure after insert");
		assertSame(failure, assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(status -> {
			dot(id);
			assertEquals(1L, jdbc.queryForObject("SELECT last_seq FROM matches WHERE match_id = ?", Long.class, id));
			assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM deliveries WHERE match_id = ?", Integer.class, id));
			throw failure;
		})));
		assertEquals(fresh, matches.recover(id));
		assertTrue(matches.since(id, 0).isEmpty());
		assertEquals(1, dot(id).seq());
	}

	@Test
	void primaryKeyRejectsDuplicateStoredSequence() {
		create("unique");
		dot("unique");
		assertThrows(DuplicateKeyException.class, () -> jdbc.update("""
				INSERT INTO deliveries SELECT * FROM deliveries WHERE match_id = ? AND seq = ?
				""", "unique", 1));
		assertEquals(List.of(1L), sequences("unique", 0));
	}

	@Test
	void missingTailFailsRecoveryReplayAndAppend() {
		String id = "broken";
		create(id);
		dot(id);
		jdbc.update("DELETE FROM deliveries WHERE match_id = ? AND seq = ?", id, 1);
		assertThrows(IllegalStateException.class, () -> matches.recover(id));
		assertThrows(IllegalStateException.class, () -> matches.since(id, 0));
		assertThrows(IllegalStateException.class, () -> dot(id));
	}

	@Test
	void identicalConcurrentDotsBothCommit() throws Exception {
		create("same");
		assertEquals(List.of(1L, 2L), race("same", "same"));
		assertEquals(List.of(1L, 2L), sequences("same", 0));
		Score score = matches.recover("same");
		assertEquals(2, score.seq());
		assertEquals(2, score.legalBalls());
		assertEquals(0, score.runs());
	}

	@Test
	void independentMatchesEachStartAtOne() throws Exception {
		create("left");
		create("right");
		assertEquals(List.of(1L, 1L), race("left", "right"));
		for (String id : List.of("left", "right")) {
			assertEquals(List.of(1L), sequences(id, 0));
			assertEquals(1, matches.recover(id).seq());
		}
	}

	@Test
	void exactlyOneWriterCanFinishAnOverLimitedInnings() throws Exception {
		matches.create("last", "first", 1, OptionalInt.empty());
		for (int i = 0; i < 5; i++) {
			dot("last");
		}
		assertEquals(List.of(-1L, 6L), race("last", "last"));
		assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L), sequences("last", 0));
		Score finalScore = matches.recover("last");
		assertTrue(finalScore.ended());
		assertEquals(6, finalScore.seq());
		assertEquals("1.0", finalScore.overs());
	}

	private List<Long> race(String first, String second) throws Exception {
		var barrier = new CyclicBarrier(2);
		var pool = Executors.newFixedThreadPool(2);
		try {
			var left = pool.submit(() -> writeAtBarrier(first, barrier));
			var right = pool.submit(() -> writeAtBarrier(second, barrier));
			return List.of(left.get(15, TimeUnit.SECONDS), right.get(15, TimeUnit.SECONDS))
					.stream().sorted().toList();
		} finally {
			pool.shutdownNow();
			assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
		}
	}

	private long writeAtBarrier(String id, CyclicBarrier barrier) throws Exception {
		barrier.await(5, TimeUnit.SECONDS);
		try {
			return dot(id).seq();
		} catch (IllegalStateException closed) {
			assertEquals("Innings has ended", closed.getMessage());
			return -1L;
		}
	}
}
