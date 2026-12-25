package com.krikbuzz.live.persistence;

import java.util.OptionalInt;

import com.krikbuzz.live.KrikbuzzLiveApplication;
import com.krikbuzz.live.PostgresTestSupport;
import com.krikbuzz.live.persistence.DemoSimulator.Outcome;
import com.krikbuzz.live.scoring.Score;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static com.krikbuzz.live.scoring.Delivery.Kind.*;
import static com.krikbuzz.live.scoring.FixtureA.*;
import static org.junit.jupiter.api.Assertions.*;

class FeedRecoveryTest extends PostgresTestSupport {
	private ConfigurableApplicationContext start() {
		return new SpringApplicationBuilder(KrikbuzzLiveApplication.class)
				.web(WebApplicationType.NONE)
				.initializers(app -> TestPropertyValues.of(databaseProperties()).applyTo(app))
				.run();
	}

	@Test
	void upgradePopulatedV1ThenRestartMidOverAndAtBothBoundaries() {
		var db = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
		Flyway.configure().dataSource(db).target("1").load().migrate();
		var jdbc = new JdbcTemplate(db);
		jdbc.execute("""
				INSERT INTO matches VALUES ('demo', 9, 'first');
				INSERT INTO innings VALUES ('demo', 'first', 0, 2, NULL);
				""");
		for (var d : EVENTS) {
			jdbc.update("INSERT INTO deliveries VALUES (?, ?, ?, ?, ?, ?, ?)", d.matchId(), d.inningsId(),
					d.seq(), d.strikerId(), d.bowlerId(), d.kind().name(), d.batRuns());
		}
		Score score = Score.start(FIRST);
		try (var context = start()) {
			assertTrue(context.getBeansOfType(DemoClock.class).isEmpty());
			var reader = context.getBean(FeedReader.class);
			var history = reader.page("demo", 0, 9);
			for (int i = 0; i < EVENTS.size(); i++) {
				score = score.apply(EVENTS.get(i));
				var ball = history.get(i);
				assertNull(ball.recordedAtMs());
				assertEquals(score.startedOver(), ball.startedOver());
				assertEquals(score.completedOver(), ball.completedOver());
				assertEquals(score.latestOver().orElseThrow().number(), ball.over());
				assertEquals(new Feed.Totals(score.runs(), score.wickets(), score.legalBalls(),
						score.overs(), score.runRate()), ball.score());
			}
			var simulator = context.getBean(DemoSimulator.class);
			assertEquals(score, simulator.initialize());
			score = simulator.tick(new Outcome(NO_BALL, 1));
			assertTrue(score.freeHit());
		}
		try (var context = start()) {
			var simulator = context.getBean(DemoSimulator.class);
			assertEquals(score, simulator.initialize());
			score = simulator.tick(new Outcome(WICKET, 0));
			assertEquals(1, score.wickets());
			var next = context.getBean(FeedReader.class).page("demo", 10, 11).getFirst();
			assertEquals("kites-3", next.strikerId());
			assertEquals("waves-8", next.bowlerId());
			assertNotNull(next.recordedAtMs());
			while (!score.ended()) {
				score = simulator.tick(new Outcome(RUNS, 0));
			}
			assertEquals(12, score.legalBalls());
		}
		try (var context = start()) {
			var simulator = context.getBean(DemoSimulator.class);
			assertEquals(score, simulator.initialize());
			long last = score.seq();
			assertThrows(IllegalArgumentException.class, () -> simulator.tick(new Outcome(RUNS, 5)));
			assertEquals(score, simulator.initialize()); // opening rolled back with failed append
			var chase = simulator.tick(new Outcome(RUNS, 6));
			assertEquals(last + 1, chase.seq());
			assertEquals(OptionalInt.of(score.runs() + 1), chase.innings().target());
			while (!chase.ended()) {
				chase = simulator.tick(new Outcome(RUNS, 6));
			}
			assertTrue(chase.targetReached());
			score = chase;
		}
		try (var context = start()) {
			var simulator = context.getBean(DemoSimulator.class);
			assertEquals(score, simulator.initialize());
			var fresh = simulator.tick(new Outcome(WIDE, 0));
			assertEquals(score.seq() + 1, fresh.seq());
			assertEquals("game-2-1", fresh.innings().inningsId());
			assertEquals(0, fresh.legalBalls());
			assertEquals(1, fresh.runs());
			assertEquals(1, fresh.batterRuns().size());
			var balls = context.getBean(FeedReader.class).page("demo", score.seq() - 1, fresh.seq());
			assertEquals("waves", balls.getFirst().result());
			assertNull(balls.getLast().result());
		}
	}
}
