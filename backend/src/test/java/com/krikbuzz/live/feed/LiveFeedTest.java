package com.krikbuzz.live.feed;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import com.krikbuzz.live.PostgresTestSupport;
import com.krikbuzz.live.persistence.DemoSimulator;
import com.krikbuzz.live.persistence.DemoSimulator.Outcome;
import com.krikbuzz.live.persistence.FeedReader;
import com.krikbuzz.live.persistence.MatchService;
import com.krikbuzz.live.scoring.Score;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static com.krikbuzz.live.scoring.Delivery.Kind.*;
import static com.krikbuzz.live.scoring.FixtureA.EVENTS;
import static com.krikbuzz.live.scoring.FixtureA.FIRST;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT;

@SpringBootTest(webEnvironment = RANDOM_PORT, properties =
		"krikbuzz.allowed-origins=http://localhost:5173,http://127.0.0.1:5173,https://cricket.example")
class LiveFeedTest extends PostgresTestSupport {
	private final HttpClient client = HttpClient.newHttpClient();
	@LocalServerPort int port;
	@Autowired MatchService matches;
	@Autowired DemoSimulator simulator;
	@Autowired ObjectMapper mapper;
	@Autowired TransactionTemplate transaction;
	@MockitoSpyBean LiveFeed feed;
	@MockitoSpyBean FeedReader reader;

	private HttpResponse<String> request(String path, String method) throws Exception {
		var uri = URI.create("http://127.0.0.1:" + port + "/api/matches" + path);
		return client.send(HttpRequest.newBuilder(uri).method(method, HttpRequest.BodyPublishers.noBody()).build(),
				HttpResponse.BodyHandlers.ofString());
	}

	private JsonNode get(String path) throws Exception {
		var response = request(path, "GET");
		assertEquals(200, response.statusCode(), response.body());
		return mapper.readTree(response.body());
	}

	private JsonNode match(String id) throws Exception {
		for (var match : get("").get("matches")) {
			if (id.equals(match.get("id").asString())) {
				return match;
			}
		}
		throw new AssertionError("Missing match " + id);
	}

	private URI ws(String query) {
		return URI.create("ws://127.0.0.1:" + port + "/ws?" + query);
	}

	private void rejected(String query, int expected, String origin) {
		var builder = client.newWebSocketBuilder();
		if (origin != null) {
			builder.header("Origin", origin);
		}
		var failure = assertThrows(CompletionException.class,
				() -> builder.buildAsync(ws(query), new WebSocket.Listener() {}).join());
		assertEquals(expected, assertInstanceOf(WebSocketHandshakeException.class, failure.getCause())
				.getResponse().statusCode(), query);
	}

	private class Fan implements WebSocket.Listener, AutoCloseable {
		final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
		final CompletableFuture<Integer> closed = new CompletableFuture<>();
		final StringBuilder partial = new StringBuilder();
		final WebSocket socket;

		Fan(String id, int since) {
			socket = client.newWebSocketBuilder().header("Origin", "http://localhost:5173")
					.buildAsync(ws("matchId=" + id + "&since=" + since), this).join();
		}

		@Override
		public CompletionStage<?> onText(WebSocket socket, CharSequence text, boolean last) {
			partial.append(text);
			if (last) {
				messages.add(partial.toString());
				partial.setLength(0);
			}
			socket.request(1);
			return null;
		}

		@Override
		public void onError(WebSocket socket, Throwable failure) {
			closed.completeExceptionally(failure);
			messages.add("");
		}

		@Override
		public CompletionStage<?> onClose(WebSocket socket, int code, String reason) {
			closed.complete(code);
			messages.add(""); // Wake a waiting assertion on an unexpected server close.
			return null;
		}

		JsonNode take(long seq) throws Exception {
			String message = messages.poll(8, TimeUnit.SECONDS);
			assertNotNull(message, "Missing seq " + seq);
			assertFalse(message.isEmpty(), "Socket closed with " + closed.getNow(-1) + " before seq " + seq);
			var ball = mapper.readTree(message);
			assertEquals(seq, ball.get("seq").asLong());
			assertEquals("ball", ball.get("type").asString());
			return ball;
		}

		@Override
		public void close() {
			if (!closed.isDone() && !socket.isOutputClosed()) {
				try {
					socket.sendClose(1000, "done").join();
				} catch (CompletionException race) {
					if (!socket.isInputClosed()) {
						throw race;
					}
				}
			}
			closed.orTimeout(5, TimeUnit.SECONDS).join();
		}
	}

	private void create(String id) {
		matches.create(id, "first", 5, OptionalInt.empty());
	}

	private void append(String id, int runs) {
		matches.append(id, "first", "A", "X", RUNS, runs);
	}

	@Test
	void validatesBothCursorsOriginsAndReadOnlyRoutes() throws Exception {
		create("empty");
		assertEquals(0, match("empty").at("/score/legalBalls").asInt());
		assertEquals(0, match("empty").get("currentOver").size());
		for (var bad : List.of("-1", "", "abc", "1.0", "%2B1", "9223372036854775808", "1&since=2")) {
			assertEquals(400, request("/empty/balls?since=" + bad, "GET").statusCode(), bad);
			rejected("matchId=empty&since=" + bad, 400, null);
		}
		assertEquals(404, request("/unknown/balls", "GET").statusCode());
		assertEquals(404, request("/empty/simulate", "POST").statusCode());
		assertEquals(404, request("/demo/simulate", "POST").statusCode());
		rejected("matchId=empty&since=1", 409, null);
		rejected("matchId=absent", 404, null);
		rejected("since=0", 400, null);
		rejected("matchId=", 400, null);
		rejected("matchId=empty", 403, "https://example.invalid");
		for (String origin : List.of("https://cricket.example", "http://127.0.0.1:" + port)) {
			var socket = client.newWebSocketBuilder().header("Origin", origin)
					.buildAsync(ws("matchId=empty"), new WebSocket.Listener() {}).join();
			socket.sendClose(1000, "done").join();
		}
	}

	@Test
	void persistedSnapshotsAndOverStripFollowScoreEvenWhenAnExtraOpensPlay() throws Exception {
		create("fixture");
		Score score = Score.start(FIRST);
		for (var d : EVENTS) {
			score = score.apply(d);
			matches.append("fixture", "first", d.strikerId(), d.bowlerId(), d.kind(), d.batRuns());
			var current = match("fixture");
			var over = current.get("currentOver");
			assertEquals(score.latestOver().orElseThrow().deliveries().size(), over.size());
			var ball = over.get(over.size() - 1);
			assertEquals(d.seq(), current.get("lastSeq").asLong());
			assertEquals(current.get("score"), ball.get("score"));
			assertEquals(score.runs(), ball.at("/score/runs").asInt());
			assertEquals(score.wickets(), ball.at("/score/wickets").asInt());
			assertEquals(score.legalBalls(), ball.at("/score/legalBalls").asInt());
			assertEquals(score.overs(), ball.at("/score/overs").asString());
			assertEquals(score.runRate(), ball.at("/score/runRate").asString());
			assertEquals(score.startedOver(), ball.get("startedOver").asBoolean());
			assertEquals(score.completedOver(), ball.get("completedOver").asBoolean());
		}
	}

	@Test
	void dispatcherBehindReplaySkipsOverlapAndRejectsGaps() throws Exception {
		var channel = new LiveFeed.Channel(5);
		var next = CompletableFuture.supplyAsync(() -> {
			try {
				return channel.next(7);
			} catch (InterruptedException ex) {
				throw new AssertionError(ex);
			}
		});
		for (long seq = 6; seq <= 8; seq++) {
			channel.publish(new LiveFeed.Frame(seq, new byte[1]));
		}
		assertEquals(8, next.get(5, TimeUnit.SECONDS).seq());
		assertThrows(IllegalStateException.class, () -> channel.publish(new LiveFeed.Frame(10, new byte[1])));
		channel.fail();
		assertNull(channel.next(8));
	}

	@Test
	void pagedReplayCrossesCyclesAndPreservesEveryExtraAndResult() throws Exception {
		simulator.initialize();
		assertEquals(0, match("demo").get("lastSeq").asLong());
		for (int i = 0; i < 3; i++) {
			for (int innings = 1; innings <= 2; innings++) {
				simulator.tick(new Outcome(WIDE, 0));
				simulator.tick(new Outcome(NO_BALL, 1));
				for (int legal = 1; legal <= 30; legal++) {
					simulator.tick(new Outcome(RUNS, 0));
				}
			}
		}
		var all = get("/demo/balls").get("balls");
		assertEquals(192, all.size());
		try (var fan = new Fan("demo", 0)) {
			for (int i = 0; i < all.size(); i++) {
				var ball = all.get(i);
				assertEquals(i + 1, ball.get("seq").asInt());
				assertEquals(1 + i / 64, ball.get("game").asInt());
				assertEquals(1 + i / 32 % 2, ball.get("innings").asInt());
				assertEquals(Math.max(0, i % 32 - 1), ball.at("/score/legalBalls").asInt());
				assertEquals(i % 32 < 2 ? 1 : 0, ball.get("extras").asInt());
				assertTrue(ball.get("recordedAtMs").asLong() > 0);
				assertEquals(ball, fan.take(i + 1));
			}
			assertEquals("tie", all.get(191).get("result").asString());
			var summary = match("demo");
			assertEquals(192, summary.get("lastSeq").asLong());
			assertEquals(all.get(191).get("score"), summary.get("score"));
			assertEquals(6, summary.get("currentOver").size());
			assertEquals(all.get(191), summary.at("/currentOver/5"));
			assertTrue(summary.get("completedOver").asBoolean());
			assertEquals(129, get("/demo/balls?since=63").get("balls").size());
			assertEquals(0, get("/demo/balls?since=192").get("balls").size());
			assertEquals(0, get("/demo/balls?since=9223372036854775807").get("balls").size());
			simulator.tick(new Outcome(WIDE, 0));
			assertEquals(4, fan.take(193).get("game").asInt());
		}
	}

	// Block one real connection just before its first network write, after H is fixed.
	private void pauseFirstSend(CountDownLatch paused, CountDownLatch release) throws Exception {
		var first = new java.util.concurrent.atomic.AtomicBoolean(true);
		doAnswer(call -> {
			if (first.compareAndSet(true, false)) {
				paused.countDown();
				assertTrue(release.await(15, TimeUnit.SECONDS));
			}
			return call.callRealMethod();
		}).when(feed).send(any(), any());
	}

	@Test
	void commitDuringReplayThenAfterHandoffAndRollbackWithoutLeaking() throws Exception {
		create("race");
		create("other");
		append("race", 0);
		append("race", 1);
		append("race", 2);
		var paused = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		pauseFirstSend(paused, release);
		try (var slow = new Fan("race", 1)) {
			assertTrue(paused.await(5, TimeUnit.SECONDS));
			try (var fast = new Fan("race", 3); var other = new Fan("other", 0)) {
				append("race", 3);
				append("other", 6);
				var fourth = fast.take(4);
				assertEquals("other", other.take(1).get("matchId").asString());
				release.countDown();
				var replay = get("/race/balls?since=1").get("balls");
				assertEquals(replay.get(0), slow.take(2));
				assertEquals(replay.get(1), slow.take(3));
				assertEquals(fourth, slow.take(4));
				assertEquals(replay.get(2), fourth);
				transaction.executeWithoutResult(tx -> {
					append("race", 6);
					CompletableFuture.runAsync(() -> append("other", 4)).join();
					try {
						assertEquals(4, other.take(2).get("batRuns").asInt());
					} catch (Exception e) {
						throw new AssertionError(e);
					}
					tx.setRollbackOnly();
				});
				append("race", 4);
				var fifth = slow.take(5);
				assertEquals(4, fifth.get("batRuns").asInt());
				assertEquals(fifth, fast.take(5));
				assertEquals(get("/race/balls?since=4").at("/balls/0"), fifth);
				append("race", 1);
				assertEquals(fast.take(6), slow.take(6));
			}
		} finally {
			release.countDown();
		}
	}

	@Test
	void stalledWriterLosesItsWindowWhileHealthyFanContinuesAndCanResume() throws Exception {
		create("slow");
		append("slow", 0);
		var paused = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		pauseFirstSend(paused, release);
		try (var slow = new Fan("slow", 0)) {
			assertTrue(paused.await(5, TimeUnit.SECONDS));
			try (var fast = new Fan("slow", 1)) {
				for (int i = 2; i <= 4; i++) {
					matches.append("slow", "first", "A".repeat(100_000), "X", RUNS, 0);
					fast.take(i);
				}
				release.countDown();
				slow.take(1);
				assertEquals(1013, slow.closed.get(5, TimeUnit.SECONDS));
				try (var resumed = new Fan("slow", 1)) {
					for (int i = 2; i <= 4; i++) {
						resumed.take(i);
					}
					append("slow", 1);
					assertEquals(fast.take(5), resumed.take(5));
				}
			}
		} finally {
			release.countDown();
		}
	}

	// Inspect ownership under the registry lock without adding a production diagnostics API.
	private LiveFeed.Channel registered(String id) {
		synchronized (feed) {
			var channels = (Map<?, ?>) ReflectionTestUtils.getField(feed, "channels");
			return (LiveFeed.Channel) channels.get(id);
		}
	}

	private void assertRetired(LiveFeed.Channel channel, int remainingFans) {
		synchronized (feed) {
			var task = (ScheduledFuture<?>) ReflectionTestUtils.getField(channel, "polling");
			assertTrue(task.isCancelled());
			assertEquals(remainingFans, ReflectionTestUtils.getField(channel, "fans"));
		}
	}

	@Test
	void concurrentReconnectsRecoverBeforeFailedWriterUnregisters() throws Exception {
		String id = "replacement";
		create(id);
		append(id, 1);
		var paused = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		pauseFirstSend(paused, release);
		try (var old = new Fan(id, 0)) {
			assertTrue(paused.await(5, TimeUnit.SECONDS));
			var failed = registered(id);
			try (var witness = new Fan(id, 0)) {
				witness.take(1);
				// Only the dispatcher requests an empty page. Handshakes and replay stay real.
				doThrow(new TransientDataAccessResourceException("Injected poll failure"))
						.doCallRealMethod().when(reader).page(id, 1, 1);
				assertEquals(1013, witness.closed.get(5, TimeUnit.SECONDS));
			}
			assertFalse(old.closed.isDone());
			assertRetired(failed, 1);
			assertNull(registered(id));
			append(id, 2);
			var start = new CyclicBarrier(2);
			try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
				Callable<Fan> reconnect = () -> {
					start.await(5, TimeUnit.SECONDS);
					return new Fan(id, 1);
				};
				var left = pool.submit(reconnect);
				var right = pool.submit(reconnect);
				try (var a = left.get(5, TimeUnit.SECONDS); var b = right.get(5, TimeUnit.SECONDS)) {
					var replay = get("/" + id + "/balls?since=1").at("/balls/0");
					assertEquals(replay, a.take(2));
					assertEquals(replay, b.take(2));
					var replacement = registered(id);
					assertNotSame(failed, replacement);
					append(id, 3);
					assertEquals(a.take(3), b.take(3));
					verify(reader).page(id, 2, 3);
					assertFalse(old.closed.isDone());
					release.countDown();
					assertEquals(1013, old.closed.get(5, TimeUnit.SECONDS));
					assertRetired(failed, 0);
					assertSame(replacement, registered(id));
					try (var late = new Fan(id, 2)) {
						assertEquals(get("/" + id + "/balls?since=2").at("/balls/0"), late.take(3));
						append(id, 4);
						var live = get("/" + id + "/balls?since=2").at("/balls/1");
						assertEquals(live, a.take(4));
						assertEquals(live, b.take(4));
						assertEquals(live, late.take(4));
						verify(reader).page(id, 3, 4);
					}
				}
			}
		} finally {
			release.countDown();
		}
	}

	@Test
	void continuingPollFailureStopsEachTaskUntilAnotherConnection() throws Exception {
		String id = "unavailable";
		create(id);
		var attempts = new LinkedBlockingQueue<LiveFeed.Channel>();
		doAnswer(call -> {
			attempts.add(registered(id));
			throw new TransientDataAccessResourceException("Persistent poll failure");
		}).when(reader).page(id, 0, 0);

		for (int attempt = 0; attempt < 2; attempt++) {
			try (var fan = new Fan(id, 0)) {
				assertEquals(1013, fan.closed.get(5, TimeUnit.SECONDS));
				assertRetired(attempts.remove(), 0);
				assertNull(registered(id));
				assertTrue(attempts.isEmpty());
			}
		}
	}

	@Test
	void transportErrorLetsWriterFinishBeforeClosingSocket() throws Exception {
		create("transport");
		append("transport", 1);
		var sending = new CompletableFuture<WebSocketSession>();
		var release = new CountDownLatch(1);
		doAnswer(call -> {
			sending.complete(call.getArgument(0));
			try {
				release.await(10, TimeUnit.SECONDS);
			} catch (InterruptedException cancelled) {
				// Hold the send open until the test has checked the transport callback.
				release.await(10, TimeUnit.SECONDS);
			}
			throw new java.io.IOException("Injected write failure");
		}).when(feed).send(any(), any());
		try (var fan = new Fan("transport", 0)) {
			try {
				var socket = sending.get(5, TimeUnit.SECONDS);
				feed.handleTransportError(socket, new java.io.IOException("Transport error"));
				assertTrue(socket.isOpen());
			} finally {
				release.countDown();
			}
			assertEquals(1011, fan.closed.get(5, TimeUnit.SECONDS));
			assertNull(registered("transport"));
		}
	}

	@Test
	void disconnectDuringReplayInterruptsWriter() throws Exception {
		create("leave");
		append("leave", 1);
		var paused = new CountDownLatch(1);
		var stopped = new CountDownLatch(1);
		doAnswer(call -> {
			paused.countDown();
			try {
				new CountDownLatch(1).await(10, TimeUnit.SECONDS);
			} catch (InterruptedException interrupted) {
				stopped.countDown();
			}
			return null;
		}).when(feed).send(any(), any());
		try (var fan = new Fan("leave", 0)) {
			assertTrue(paused.await(5, TimeUnit.SECONDS));
		}
		assertTrue(stopped.await(5, TimeUnit.SECONDS));
	}
}
