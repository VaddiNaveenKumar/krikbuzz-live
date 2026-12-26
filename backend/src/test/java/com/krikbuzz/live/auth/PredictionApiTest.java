package com.krikbuzz.live.auth;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.krikbuzz.live.PostgresTestSupport;
import com.krikbuzz.live.persistence.DemoSimulator;
import com.krikbuzz.live.persistence.FeedReader;
import com.krikbuzz.live.persistence.Predictions;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static com.krikbuzz.live.scoring.Delivery.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "spring.datasource.hikari.pool-name=PredictionTests")
@DirtiesContext
class PredictionApiTest extends PostgresTestSupport {
	private static final String OCCURRENCE = "X-Expected-Occurrence";

	// Observe only this optional field at the servlet boundary. HTTP clients can trim or omit blanks.
	@TestConfiguration(proxyBeanMethods = false)
	static class HeaderProbe {
		volatile List<String> received;

		@Bean
		Filter observeOccurrence() {
			return (request, response, chain) -> {
				var http = (HttpServletRequest) request;
				received = Collections.list(http.getHeaders(OCCURRENCE));
				chain.doFilter(request, response);
			};
		}
	}

	@Autowired HeaderProbe probe;
	private static final String PICKS = "demo/predictions";
	private static final String BOARD = "demo/leaderboard";
	private static final String FIRST = """
			{"innings":1,"over":1,"bucket":"0-5"}""";
	private final String password = UUID.randomUUID().toString();
	private final HttpClient client = HttpClient.newHttpClient();
	@LocalServerPort int port;
	@Autowired JdbcTemplate jdbc;
	@Autowired DemoSimulator demo;
	@Autowired Predictions predictions;
	@Autowired Accounts accounts;
	@Autowired FeedReader reader;
	@Autowired TransactionTemplate transactions;
	@Autowired ObjectMapper mapper;
	Accounts.Session fan;

	private Accounts.Session signup(String email) {
		return accounts.signup(email + "@example.test", password, "Same name");
	}

	@BeforeEach
	void prepare() {
		jdbc.execute("TRUNCATE matches, users CASCADE");
		demo.initialize();
		fan = signup("one");
	}

	private HttpResponse<String> request(String path, String token, String body, Long occurrence) throws Exception {
		return send(path, token, body, occurrence == null ? List.of() : List.of(occurrence.toString()));
	}

	private HttpResponse<String> send(String path, String token, String body, List<String> occurrences) throws Exception {
		var uri = URI.create("http://127.0.0.1:" + port + "/api/matches/" + path);
		var request = HttpRequest.newBuilder(uri);
		if (token != null) request.header("Authorization", "Bearer " + token);
		for (String value : occurrences) request.header(OCCURRENCE, value);
		if (body != null) request.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body));
		return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
	}

	private JsonNode check(int expected, String path, String token, String body) throws Exception {
		var response = request(path, token, body, null);
		assertEquals(expected, response.statusCode());
		assertFalse(response.body().contains("@"));
		if (token != null) assertFalse(response.body().contains(token));
		return mapper.readTree(response.body());
	}

	private void dots(int count) {
		for (int i = 0; i < count; i++) demo.tick(new DemoSimulator.Outcome(RUNS, 0));
	}

	@Test
	void malformedOccurrenceNeverConsumesTheOpenPick() throws Exception {
		assertEquals(new Predictions.Target(1, 1, 1, 1, 0), predictions.target("demo"));
		for (var values : List.of(List.of(""), List.of("   "), List.of("bad"), List.of("1.5"),
				List.of("+1"), List.of("-1"), List.of("9223372036854775808"), List.of("1,1"),
				List.of("1", "1"), List.of("1", "2"))) {
			probe.received = null;
			var rejected = send(PICKS, fan.token(), FIRST, values);
			assertEquals(values.stream().map(String::strip).toList(), probe.received);
			assertEquals(400, rejected.statusCode(), values::toString);
			assertEquals("invalid_prediction", mapper.readTree(rejected.body()).get("error").asString());
			assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM predictions", Integer.class));
			assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM prediction_totals", Integer.class));
		}
		check(200, PICKS, fan.token(), FIRST);
		assertEquals(List.of(), probe.received);
		assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM predictions", Integer.class));
		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM prediction_totals", Integer.class));
	}

	@Test
	void validOccurrenceMustMatchAndDoesNotOverrideDuplicateProtection() throws Exception {
		var stale = request(PICKS, fan.token(), FIRST, 3L);
		assertEquals(409, stale.statusCode());
		assertEquals("stale_occurrence", mapper.readTree(stale.body()).get("error").asString());
		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM predictions", Integer.class));
		assertEquals(200, request(PICKS, fan.token(), FIRST, 1L).statusCode());
		assertEquals(409, request(PICKS, fan.token(), FIRST, 1L).statusCode());
		assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM predictions", Integer.class));
		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM prediction_totals", Integer.class));
	}

	@Test
	void contractAndEligibility() throws Exception {
		String token = accounts.login(fan.user().email(), password).token();
		check(401, PICKS, null, FIRST);
		check(401, PICKS, null, null);
		check(401, PICKS, "invalid", FIRST);
		check(404, "absent/predictions", token, FIRST);
		check(404, "absent/leaderboard", null, null);
		for (var body : List.of("{}", "{", "null", FIRST.replace("0-5", "11"), FIRST.replace(":1", ":0"),
				FIRST.replace(":1", ":1.2"), FIRST.replace(":1", ":\"1\""), FIRST.replace("}", ",\"userId\":4}"))) {
			check(400, PICKS, token, body);
		}
		dots(1);
		assertEquals("already_started", check(409, PICKS, token, FIRST).get("error").asString());
		check(409, PICKS, token, FIRST.replace(":1", ":2"));
		check(409, PICKS, token, FIRST.replace("over\":1", "over\":6"));
		String body = """
				{"innings":1,"over":2,"bucket":"6-10"}""";
		check(200, PICKS, token, body);
		assertEquals("duplicate_pick", check(409, PICKS, fan.token(), body).get("error").asString());
		assertEquals("6-10", check(200, PICKS, token, null).at("/pending/0/bucket").asString());
		assertFalse(check(200, "demo/prediction-target", null, null).has("pending"));
		assertEquals(0, check(200, BOARD, null, null).get("leaders").size());
		jdbc.update("UPDATE users SET role='admin'");
		check(403, PICKS, token, body);
		check(403, PICKS, token, null);
		jdbc.update("UPDATE fan_sessions SET created_at=now()-interval '2 days', expires_at=now()-interval '1 day'");
		check(401, PICKS, token, body);
	}

	private void pickAll(List<Accounts.Session> fans, int over) {
		for (int i = 0; i < 3; i++) predictions.submit("demo", fans.get(i).user().id(), 1, over,
				List.of("0-5", "6-10", "11+").get(i), 1L);
	}

	private List<Long> totals(List<Accounts.Session> fans) {
		return fans.stream().map(f -> predictions.mine("demo", f.user().id()).standing().points()).toList();
	}

	@Test
	void extrasRollbackTiesAndReplay() throws Exception {
		var fans = List.of(fan, signup("two"), signup("three"));
		pickAll(fans, 1);
		demo.tick(new DemoSimulator.Outcome(WIDE, 0));
		check(409, PICKS, fan.token(), FIRST);
		assertEquals(2, predictions.target("demo").over());
		demo.tick(new DemoSimulator.Outcome(NO_BALL, 4));
		dots(5);
		assertTrue(predictions.leaderboard("demo").leaders().isEmpty());
		transactions.executeWithoutResult(tx -> {
			dots(1);
			assertEquals(List.of(3L, 10L, 3L), totals(fans));
			tx.setRollbackOnly();
		});
		assertEquals(7, reader.last("demo"));
		assertTrue(predictions.leaderboard("demo").leaders().isEmpty());
		dots(1);
		var score = demo.initialize();
		assertEquals(8, score.seq());
		assertEquals(6, score.legalBalls());
		assertEquals(6, score.runs());
		assertEquals(List.of(3L, 10L, 3L), totals(fans));
		pickAll(fans, 2);
		for (int runs : List.of(0, 0, 0, 1, 4, 6)) demo.tick(new DemoSimulator.Outcome(RUNS, runs));
		assertEquals(List.of(3L, 13L, 13L), totals(fans));
		var board = check(200, BOARD, null, null);
		assertEquals(3, board.get("leaders").size());
		assertEquals(fans.get(1).user().id(), board.at("/leaders/0/userId").asLong());
		assertEquals(1, board.at("/leaders/1/rank").asInt());
		assertEquals(3, board.at("/leaders/2/rank").asInt());
		assertFalse(board.toString().contains("bucket"));
		assertEquals(14, check(200, "demo/balls?since=0", null, null).get("balls").size());
		assertEquals(board, check(200, BOARD, null, null));
	}

	@Test
	void outsideTopTwentyStillHasAPrivateRank() {
		jdbc.execute("""
				INSERT INTO users(email, name, password_hash)
				SELECT i || '@example.test', 'Same name', 'unused' FROM generate_series(1,21) i;
				INSERT INTO predictions(match_id, occurrence, over_number, user_id, bucket)
				SELECT 'demo', 1, 1, id, '0-5' FROM users WHERE email <> 'one@example.test';
				""");
		long id = fan.user().id();
		predictions.submit("demo", id, 1, 1, "11+", null);
		dots(6);
		var leaders = predictions.leaderboard("demo").leaders();
		assertEquals(20, leaders.size());
		assertTrue(leaders.stream().allMatch(entry -> entry.rank() == 1 && entry.points() == 10));
		assertEquals(22, predictions.mine("demo", id).standing().rank());
	}

	@Test
	void finalOverNextInningsWinningWideAndNewGame() throws Exception {
		long id = fan.user().id();
		predictions.submit("demo", id, 1, 1, "11+", 1L);
		dots(1);
		predictions.submit("demo", id, 1, 2, "11+", 1L);
		dots(23);
		predictions.submit("demo", id, 1, 5, "11+", 1L);
		dots(1);
		predictions.submit("demo", id, 2, 1, "0-5", 2L);
		dots(5);
		assertTrue(demo.initialize().completedOver());
		assertEquals(0, predictions.mine("demo", id).standing().points());
		assertEquals(1, predictions.mine("demo", id).pending().size());
		dots(1);
		predictions.submit("demo", id, 2, 2, "6-10", 2L);
		var chase = demo.tick(new DemoSimulator.Outcome(WIDE, 0));
		assertTrue(chase.ended());
		assertFalse(chase.completedOver());
		var state = predictions.mine("demo", id);
		assertEquals(10, state.standing().points());
		assertEquals(2, state.latest().size());
		assertTrue(state.latest().stream().anyMatch(p -> p.status().equals("void") && p.points() == null));
		assertEquals(new Predictions.Target(2, 1, 3, 1, 32), state.target());
		assertEquals(409, request(PICKS, fan.token(), FIRST, 1L).statusCode());
		check(200, PICKS, fan.token(), FIRST);
		demo.tick(new DemoSimulator.Outcome(NO_BALL, 0));
		assertEquals(2, predictions.target("demo").over());
		predictions.submit("demo", id, 1, 2, "0-5", 3L);
		dots(6);
		assertEquals(20, predictions.mine("demo", id).standing().points());
	}

	// Queue the first writer at the row lock before starting the second.
	private <A, B> List<Object> race(Callable<A> first, Callable<B> second) throws Exception {
		try (var pool = Executors.newVirtualThreadPerTaskExecutor();
				var connection = jdbc.getDataSource().getConnection();
				var lock = connection.createStatement()) {
			connection.setAutoCommit(false);
			lock.execute("SELECT 1 FROM matches WHERE match_id='demo' FOR UPDATE");
			var a = pool.submit(first);
			awaitBlocked(1);
			var b = pool.submit(second);
			awaitBlocked(2);
			connection.rollback();
			return List.of(a.get(8, TimeUnit.SECONDS), b.get(8, TimeUnit.SECONDS));
		}
	}

	private void awaitBlocked(int expected) throws Exception {
		long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		do {
			if (jdbc.queryForObject("""
					SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()
					AND wait_event_type='Lock' AND query LIKE 'SELECT current_innings_id%FOR UPDATE%'
					""", Integer.class) == expected) return;
			Thread.sleep(15);
		} while (System.nanoTime() < end);
		fail("Expected " + expected + " waiting writers");
	}

	@Test
	void firstEventBothOrderings() throws Exception {
		var other = signup("second");
		Callable<Long> wide = () -> demo.tick(new DemoSimulator.Outcome(WIDE, 0)).seq();
		assertEquals(List.of(200, 1L), race(() -> request(PICKS, fan.token(), FIRST, null).statusCode(), wide));
		dots(6);
		String second = FIRST.replace("over\":1", "over\":2");
		assertEquals(List.of(8L, 409), race(wide, () -> request(PICKS, other.token(), second, null).statusCode()));
		assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM predictions", Integer.class));
		assertEquals(10, check(200, BOARD, null, null).at("/leaders/0/points").asInt());
		assertEquals(8, check(200, "demo/balls?since=0", null, null).at("/balls/7/seq").asInt());
	}

	@Test
	void twoTabsAndTwoFans() throws Exception {
		String otherSession = accounts.login(fan.user().email(), password).token();
		Callable<Integer> first = () -> request(PICKS, fan.token(), FIRST, null).statusCode();
		assertEquals(List.of(200, 409), race(first,
				() -> request(PICKS, otherSession, FIRST.replace("0-5", "11+"), null).statusCode()));
		assertEquals("0-5", check(200, PICKS, otherSession, null).at("/pending/0/bucket").asString());
		var a = signup("a");
		var b = signup("b");
		assertEquals(List.of(200, 200), race(() -> request(PICKS, a.token(), FIRST, null).statusCode(),
				() -> request(PICKS, b.token(), FIRST, null).statusCode()));
		assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM predictions", Integer.class));
	}

	@Test
	void manualAndClockCrossSettlementTogether() throws Exception {
		accounts.bootstrap("operator@example.test", password);
		var admin = accounts.login("operator@example.test", password).token();
		check(200, PICKS, fan.token(), FIRST);
		dots(5);
		// A deterministic sixth legal ball and a concurrent randomly drawn manual event.
		assertEquals(List.of(6L, 7L), race(() -> demo.tick(new DemoSimulator.Outcome(RUNS, 1)).seq(),
				() -> check(200, "demo/simulate", admin, "{}").get("seq").asLong()));
		assertEquals(10, predictions.mine("demo", fan.user().id()).standing().points());
		assertEquals(6, jdbc.queryForObject("SELECT resolved_seq FROM predictions", Long.class));
	}
}
