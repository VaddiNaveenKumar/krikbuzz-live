package com.krikbuzz.live.auth;

import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.krikbuzz.live.KrikbuzzLiveApplication;
import com.krikbuzz.live.PostgresTestSupport;
import com.krikbuzz.live.persistence.FeedReader;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.*;

class AccountUpgradeTest extends PostgresTestSupport {
	private ConfigurableApplicationContext start(boolean automatic) {
		var properties = new HashMap<>(databaseProperties());
		properties.put("krikbuzz.demo.enabled", Boolean.toString(automatic));
		return new SpringApplicationBuilder(KrikbuzzLiveApplication.class)
				.web(WebApplicationType.NONE)
				.initializers(app -> TestPropertyValues.of(properties).applyTo(app)).run();
	}

	@Test
	void upgradeV2RestartLoginAndResumeWithoutAdmin() throws Exception {
		var db = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
		Flyway.configure().dataSource(db).target("2").load().migrate();
		var jdbc = new JdbcTemplate(db);
		jdbc.execute("""
				INSERT INTO matches VALUES ('demo', 1, 'game-1-1');
				INSERT INTO innings VALUES ('demo','game-1-1',0,5,NULL,1);
				INSERT INTO deliveries(match_id,innings_id,seq,striker_id,bowler_id,outcome,bat_runs,
				    total_runs,wickets,legal_balls,started_over)
				VALUES ('demo','game-1-1',1,'kites-1','waves-7','RUNS',4,4,0,1,true);
				""");
		String secret = UUID.randomUUID().toString();
		String email = "restart@example.test";
		Accounts.Session session;
		try (var context = start(false)) {
			var demo = context.getBean(FeedReader.class).matches().getFirst();
			assertEquals(1, demo.lastSeq());
			assertEquals(4, demo.score().runs());
			assertEquals("0.1", demo.score().overs());
			session = context.getBean(Accounts.class).signup(email, secret, "Fan");
			byte[] stored = jdbc.queryForObject("SELECT token_digest FROM fan_sessions", byte[].class);
			assertEquals(32, stored.length);
			assertTrue(java.security.MessageDigest.isEqual(stored, java.security.MessageDigest.getInstance("SHA-256")
					.digest(session.token().getBytes(java.nio.charset.StandardCharsets.UTF_8))));
		}
		try (var context = start(true)) {
			var accounts = context.getBean(Accounts.class);
			assertEquals(session.user(), accounts.login(email, secret).user());
			assertEquals(session.user(), accounts.resolve(session.token()));
			assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM users WHERE role='admin'", Integer.class));
			var reader = context.getBean(FeedReader.class);
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
			while (reader.last("demo") < 3 && System.nanoTime() < deadline) Thread.sleep(100);
			assertTrue(reader.last("demo") >= 3);
			assertEquals(4, reader.page("demo", 0, 1).getFirst().score().runs());
		}
	}
}
