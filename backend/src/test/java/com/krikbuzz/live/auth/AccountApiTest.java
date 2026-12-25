package com.krikbuzz.live.auth;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.krikbuzz.live.PostgresTestSupport;
import com.krikbuzz.live.persistence.DemoSimulator;
import com.krikbuzz.live.persistence.FeedReader;
import com.krikbuzz.live.scoring.Delivery;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AccountApiTest extends PostgresTestSupport {
	private static final String PLAY = "/matches/demo/simulate";
	private final HttpClient client = HttpClient.newHttpClient();
	private final String secret = " " + UUID.randomUUID() + " ";
	@LocalServerPort int port;
	@Autowired ObjectMapper mapper;
	@Autowired JdbcTemplate jdbc;
	@Autowired Accounts accounts;
	@Autowired PasswordEncoder encoder;
	@Autowired DemoSimulator simulator;
	@Autowired FeedReader reader;

	private URI url(String path) {
		return URI.create("http://127.0.0.1:" + port + "/api" + path);
	}

	private String details(String email) {
		return mapper.writeValueAsString(Map.of("email", email, "name", "  Match Fan  ", "password", secret));
	}

	private HttpResponse<String> post(String path, String token, String body) throws Exception {
		var request = HttpRequest.newBuilder(url(path));
		if (token != null) request.header("Authorization", "Bearer " + token);
		if (body != null) request.header("Content-Type", "application/json");
		var response = client.send(request.POST(body == null ? HttpRequest.BodyPublishers.noBody()
				: HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
		assertTrue(response.headers().firstValue("Set-Cookie").isEmpty());
		if (path.startsWith("/auth/")) {
			assertTrue(response.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
		}
		assertFalse(response.body().contains(secret.strip()));
		return response;
	}

	private JsonNode success(String action, String body) throws Exception {
		var response = post("/auth/" + action, null, body);
		assertEquals(200, response.statusCode());
		var json = mapper.readTree(response.body());
		assertEquals(2, json.size());
		assertTrue(json.path("token").asString().matches("[A-Za-z0-9_-]{43}"));
		var user = json.path("user");
		assertEquals(4, user.size());
		assertTrue(user.path("id").asLong() > 0);
		assertTrue(user.has("email") && user.has("name") && user.has("role"));
		return json;
	}

	private String login(String email) throws Exception {
		return success("login", mapper.writeValueAsString(Map.of("email", email, "password", secret)))
				.get("token").asString();
	}

	private void denied(String path, String token, int expected) throws Exception {
		var response = post(path, token, null);
		assertEquals(expected, response.statusCode());
		assertTrue(response.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"));
		assertEquals(1, mapper.readTree(response.body()).size());
		if (expected == 401) assertEquals("Bearer", response.headers().firstValue("WWW-Authenticate").orElseThrow());
	}

	@Test
	void rolesOnlyComeFromDatabaseAndEachSessionRevokesSeparately() throws Exception {
		String body = details("  Fan@Example.Test  ").replace("}", ",\"role\":\"admin\",\"admin\":true}");
		var signup = success("signup", body);
		var user = signup.get("user");
		assertEquals("fan", user.get("role").asString());
		assertEquals("fan@example.test", user.get("email").asString());
		assertEquals("Match Fan", user.get("name").asString());
		String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE id=?", String.class, user.get("id").asLong());
		assertTrue(hash.startsWith("$argon2id$") && encoder.matches(secret, hash));
		var wrong = post("/auth/login", null, details("fan@example.test").replace(secret, secret.strip()));
		var unknown = post("/auth/login", null, details("absent@example.test"));
		assertEquals(401, wrong.statusCode());
		assertEquals(401, unknown.statusCode());
		assertEquals(wrong.body(), unknown.body());
		assertEquals(409, post("/auth/signup", null, details("fan@example.test")).statusCode());
		String first = signup.get("token").asString();
		String second = login(" FAN@EXAMPLE.TEST ");
		assertFalse(first.equals(second));
		denied(PLAY, second, 403);
		assertEquals(204, post("/auth/logout", first, null).statusCode());
		denied(PLAY, first, 401);
		denied(PLAY, second, 403);
		jdbc.update("UPDATE users SET role='admin' WHERE id=?", user.get("id").asLong());
		assertEquals(404, post("/matches/missing/simulate", second, null).statusCode());
		jdbc.update("UPDATE users SET role='fan' WHERE id=?", user.get("id").asLong());
		denied("/matches/missing/simulate", second, 403);
		jdbc.update("""
				UPDATE fan_sessions SET created_at=now()-interval '2 days', expires_at=now()-interval '1 day'
				WHERE user_id=?
				""", user.get("id").asLong());
		denied(PLAY, second, 401);
		String current = login("fan@example.test");
		assertEquals(1, accounts.purgeExpired());
		denied(PLAY, current, 403);
	}

	@Test
	void rejectsMalformedAndOversizedInputWithoutCreatingAccounts() throws Exception {
		String valid = details("invalid@example.test");
		for (String body : List.of("{", "null", "{}", "[]", valid.replace("invalid@", "invalid"),
				valid.replace("Match Fan", ""), valid.replace("Match Fan", "a".repeat(81)),
				valid.replace(secret, " "), valid.replace(secret, "a".repeat(7)), valid.replace(secret, "a".repeat(129)),
				valid.replace("invalid", "a".repeat(256)), valid.replace("\"" + secret + "\"", "123456789"),
				valid.replace("\"" + secret + "\"", "null"))) {
			assertEquals(400, post("/auth/signup", null, body).statusCode());
		}
		assertEquals(400, post("/auth/login", null, "{}").statusCode());
		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM users WHERE email='invalid@example.test'", Integer.class));
	}

	@Test
	void duplicateRaceCommitsOneUserAndOneSession() throws Exception {
		var barrier = new CyclicBarrier(2);
		try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
			var requests = List.of("Race@example.test", " race@example.test ").stream()
					.map(email -> pool.submit(() -> {
						barrier.await(5, TimeUnit.SECONDS);
						return post("/auth/signup", null, details(email)).statusCode();
					})).toList();
			int a = requests.getFirst().get(10, TimeUnit.SECONDS);
			int b = requests.getLast().get(10, TimeUnit.SECONDS);
			assertEquals(List.of(200, 409), List.of(Math.min(a, b), Math.max(a, b)));
		}
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM users JOIN fan_sessions ON user_id=id WHERE email='race@example.test'
				""", Integer.class));
	}

	@Test
	void adminBootstrapOnlyCreatesAndCannotPromote() throws Exception {
		accounts.bootstrap("", "");
		assertThrows(IllegalStateException.class, () -> accounts.bootstrap("", secret));
		assertThrows(IllegalStateException.class, () -> accounts.bootstrap("admin@example.test", ""));
		accounts.bootstrap("Admin@example.test", secret);
		accounts.bootstrap("admin@example.test", UUID.randomUUID().toString());
		assertEquals(404, post("/matches/missing/simulate", login("admin@example.test"), null).statusCode());
		accounts.signup("collision@example.test", secret, "Fan");
		assertThrows(IllegalStateException.class, () -> accounts.bootstrap("Collision@example.test", secret));
		denied(PLAY, login("collision@example.test"), 403);
	}

	@Test
	void sessionFailureRollsBackSignup(@Autowired TransactionTemplate transactions) {
		var broken = org.mockito.Mockito.mock(Clock.class);
		org.mockito.Mockito.when(broken.instant()).thenThrow(new IllegalStateException("Clock unavailable"));
		var service = new Accounts(jdbc, transactions, encoder, broken);
		assertThrows(IllegalStateException.class, () -> service.signup("rollback@example.test", secret, "Fan"));
		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM users WHERE email='rollback@example.test'", Integer.class));
	}

	private static class Observer implements WebSocket.Listener {
		final LinkedBlockingQueue<String> frames = new LinkedBlockingQueue<>();
		final StringBuilder partial = new StringBuilder();

		@Override
		public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
			partial.append(data);
			if (last) {
				frames.add(partial.toString());
				partial.setLength(0);
			}
			socket.request(1);
			return null;
		}
	}

	@Test
	void adminAppendAndClockRaceUseTheSameCommittedStream() throws Exception {
		simulator.initialize();
		for (int i = 0; i < 30; i++) simulator.tick(new DemoSimulator.Outcome(Delivery.Kind.RUNS, 1));
		assertEquals(30L, reader.last("demo"));
		accounts.signup("reader@example.test", secret, "Reader");
		accounts.bootstrap("operator@example.test", secret);
		String fan = login("reader@example.test");
		String admin = login("operator@example.test");
		denied(PLAY, null, 401);
		denied(PLAY, UUID.randomUUID().toString(), 401);
		denied(PLAY, fan, 403);
		denied("/matches/missing/simulate", fan, 403);
		assertEquals(404, post("/matches/missing/simulate", admin, null).statusCode());
		assertEquals(400, post(PLAY, admin, "{\"runs\":6}").statusCode());
		assertEquals(30L, reader.last("demo"));

		var observer = new Observer();
		var socket = client.newWebSocketBuilder().buildAsync(
				URI.create("ws://127.0.0.1:" + port + "/ws?matchId=demo&since=30"), observer).join();
		try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
			var response = post(PLAY, admin, null);
			assertEquals(200, response.statusCode());
			var event = mapper.readTree(response.body());
			assertEquals(31, event.get("seq").asInt());
			assertEquals(2, event.get("innings").asInt());
			assertEquals(31, event.get("target").asInt());
			assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM deliveries WHERE match_id='demo' AND seq>30", Integer.class));
			assertEquals(event, mapper.readTree(observer.frames.poll(5, TimeUnit.SECONDS)));
			assertNull(observer.frames.poll(250, TimeUnit.MILLISECONDS));
			var history = client.send(HttpRequest.newBuilder(url("/matches/demo/balls?since=30")).GET().build(),
					HttpResponse.BodyHandlers.ofString());
			var balls = mapper.readTree(history.body()).get("balls");
			assertEquals(1, balls.size());
			assertEquals(event, balls.get(0));

			// Hold the match lock until PostgreSQL confirms both writers are waiting.
			// This forces genuine contention even on a fast local database.
			long clockSeq;
			JsonNode returned;
			try (var connection = jdbc.getDataSource().getConnection();
					var lock = connection.createStatement()) {
				connection.setAutoCommit(false);
				lock.execute("SELECT 1 FROM matches WHERE match_id='demo' FOR UPDATE");
				var tick = pool.submit(() -> simulator.tick().seq());
				var request = pool.submit(() -> post(PLAY, admin, "{}"));
				long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
				int blocked;
				do {
					Thread.sleep(25);
					blocked = jdbc.queryForObject("""
							SELECT count(*) FROM pg_stat_activity
							WHERE datname=current_database() AND wait_event_type='Lock'
							AND query LIKE 'SELECT current_innings_id%FOR UPDATE%'
							""", Integer.class);
				} while (blocked < 2 && System.nanoTime() < deadline);
				connection.rollback();
				assertEquals(2, blocked);
				var manual = request.get(5, TimeUnit.SECONDS);
				assertEquals(200, manual.statusCode());
				returned = mapper.readTree(manual.body());
				clockSeq = tick.get(5, TimeUnit.SECONDS);
			}
			assertEquals(33, reader.last("demo"));
			assertEquals(List.of(32L, 33L), java.util.stream.Stream.of(clockSeq, returned.get("seq").asLong()).sorted().toList());
			for (long seq = 32; seq <= 33; seq++) {
				var frame = mapper.readTree(observer.frames.poll(5, TimeUnit.SECONDS));
				assertEquals(seq, frame.get("seq").asLong());
				if (seq != clockSeq) assertEquals(returned, frame);
			}
			assertNull(observer.frames.poll(250, TimeUnit.MILLISECONDS));
		} finally {
			socket.sendClose(1000, "done").join();
		}
	}
}
