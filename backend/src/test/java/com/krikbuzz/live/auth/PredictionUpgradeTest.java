package com.krikbuzz.live.auth;

import java.util.HashMap;

import com.krikbuzz.live.KrikbuzzLiveApplication;
import com.krikbuzz.live.PostgresTestSupport;
import com.krikbuzz.live.persistence.DemoSimulator;
import com.krikbuzz.live.persistence.Predictions;
import com.krikbuzz.live.scoring.Delivery;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.*;

class PredictionUpgradeTest extends PostgresTestSupport {
	private ConfigurableApplicationContext start(boolean automatic) {
		var properties = new HashMap<>(databaseProperties());
		properties.put("krikbuzz.demo.enabled", Boolean.toString(automatic));
		return new SpringApplicationBuilder(KrikbuzzLiveApplication.class)
				.web(WebApplicationType.NONE)
				.initializers(app -> TestPropertyValues.of(properties).applyTo(app)).run();
	}

	@Test
	void upgradePopulatedV3AndRestartAfterSettlement() {
		var db = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
		Flyway.configure().dataSource(db).target("3").load().migrate();
		var jdbc = new JdbcTemplate(db);
		jdbc.execute("""
				INSERT INTO matches VALUES ('demo',1,'game-1-1');
				INSERT INTO innings VALUES ('demo','game-1-1',0,5,NULL,1);
				INSERT INTO deliveries(match_id,innings_id,seq,striker_id,bowler_id,outcome,bat_runs,
				    total_runs,wickets,legal_balls,started_over)
				VALUES ('demo','game-1-1',1,'kites-1','waves-7','RUNS',4,4,0,1,true);
				INSERT INTO users(email,name,password_hash) VALUES ('old@example.test','Old','unused');
				INSERT INTO fan_sessions SELECT decode(repeat('ab',32),'hex'),id,now(),now()+interval '1 day' FROM users;
				""");
		long fan = jdbc.queryForObject("SELECT id FROM users", Long.class);
		try (var context = start(false)) {
			assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM fan_sessions", Integer.class));
			var simulator = context.getBean(DemoSimulator.class);
			assertEquals(4, simulator.initialize().runs());
			context.getBean(Predictions.class).submit("demo", fan, 1, 2, "0-5", 1L);
			for (int i = 0; i < 11; i++) simulator.tick(new DemoSimulator.Outcome(Delivery.Kind.RUNS, 0));
		}
		try (var context = start(false)) {
			assertEquals(12, context.getBean(DemoSimulator.class).initialize().seq());
			assertEquals(10, context.getBean(Predictions.class).mine("demo", fan).standing().points());
		}
	}

}
