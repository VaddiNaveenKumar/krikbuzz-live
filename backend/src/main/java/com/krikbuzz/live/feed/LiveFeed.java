package com.krikbuzz.live.feed;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import com.krikbuzz.live.feed.SocketConfig.Subscription;
import com.krikbuzz.live.persistence.FeedReader;
import jakarta.annotation.PreDestroy;
import jakarta.websocket.Session;
import org.apache.tomcat.websocket.Constants;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.adapter.NativeWebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnWebApplication
class LiveFeed extends TextWebSocketHandler {
	private static final CloseStatus RESUME = new CloseStatus(1013, "Reconnect from last received seq");
	private final FeedReader reader;
	private final ObjectMapper mapper;
	private final Map<String, Channel> channels = new HashMap<>();
	private final Map<String, Writer> writers = new HashMap<>();
	private final ScheduledExecutorService dispatcher = Executors.newSingleThreadScheduledExecutor();
	private boolean stopping;

	LiveFeed(FeedReader reader, ObjectMapper mapper) {
		this.reader = reader;
		this.mapper = mapper;
	}

	record Frame(long seq, byte[] json) {}

	// Interrupting a virtual thread inside JDBC closes the pooled PostgreSQL socket.
	// Let that one short query return, then stop before sending or reading another page.
	private final class Writer {
		private final Thread thread;
		private boolean reading;
		private volatile CloseStatus cancellation;

		Writer(WebSocketSession socket, Subscription sub, Channel channel) {
			thread = Thread.ofVirtual().unstarted(() -> stream(socket, sub, channel, this));
		}

		synchronized void cancel(CloseStatus status) {
			cancellation = status;
			if (!reading) {
				thread.interrupt();
			}
		}

		<T> T read(Supplier<T> query) throws InterruptedException {
			synchronized (this) {
				if (cancellation != null) {
					throw new InterruptedException();
				}
				reading = true;
			}
			try {
				return query.get();
			} finally {
				synchronized (this) {
					reading = false;
					if (cancellation != null) {
						thread.interrupt();
					}
				}
			}
		}
	}

	// A single bounded log for the match. Writers carry independent offsets into it.
	static class Channel {
		private final ArrayDeque<Frame> recent = new ArrayDeque<>();
		private int bytes;
		private long through;
		private boolean failed;
		private int fans;
		private ScheduledFuture<?> polling;

		Channel(long through) {
			this.through = through;
		}

		synchronized void publish(Frame frame) {
			if (frame.seq() - 1 != through) {
				throw new IllegalStateException("Dispatcher gap");
			}
			recent.addLast(frame);
			bytes += frame.json().length;
			while (bytes > 256 * 1024 || recent.size() > 256) {
				bytes -= recent.removeFirst().json().length;
			}
			through = frame.seq();
			notifyAll();
		}

		synchronized Frame next(long delivered) throws InterruptedException {
			while (!failed && through <= delivered) {
				wait();
			}
			if (!failed) {
				// Most live readers need the newest frame.
				var iterator = recent.descendingIterator();
				while (iterator.hasNext()) {
					Frame frame = iterator.next();
					if (frame.seq() - 1 == delivered) {
						return frame;
					}
				}
			}
			return null; // Gap or evicted while sending. Never skip ahead.
		}

		synchronized void fail() {
			failed = true;
			notifyAll();
		}
	}

	private void poll(String id, Channel channel) {
		try {
			long last = reader.last(id);
			for (var ball : reader.page(id, channel.through, last)) {
				channel.publish(new Frame(ball.seq(), mapper.writeValueAsBytes(ball)));
			}
		} catch (RuntimeException failure) {
			retire(id, channel);
			LoggerFactory.getLogger(LiveFeed.class).warn("Live poll failed", failure);
		}
	}

	// Registration uses the same lock. Only live channels are ever discoverable.
	// A delayed poll or writer from an earlier generation cannot evict its successor.
	private synchronized void retire(String id, Channel channel) {
		if (channels.remove(id, channel)) {
			channel.polling.cancel(false);
			channel.fail();
		}
	}

	@Override
	public void afterConnectionEstablished(WebSocketSession socket) throws IOException {
		var sub = (Subscription) socket.getAttributes().get("subscription");
		var nativeSession = ((NativeWebSocketSession) socket).getNativeSession(Session.class);
		nativeSession.getUserProperties().put(Constants.BLOCKING_SEND_TIMEOUT_PROPERTY, 2000L);
		synchronized (this) {
			if (!stopping) {
				var channel = channels.computeIfAbsent(sub.id(), id -> {
					var c = new Channel(sub.checkedThrough());
					c.polling = dispatcher.scheduleWithFixedDelay(() -> poll(id, c), 0, 100, TimeUnit.MILLISECONDS);
					return c;
				});
				channel.fans++;
				var writer = new Writer(socket, sub, channel);
				writers.put(socket.getId(), writer);
				writer.thread.start();
				return;
			}
		}
		socket.close(CloseStatus.GOING_AWAY);
	}

	private void stream(WebSocketSession socket, Subscription sub, Channel channel, Writer writer) {
		long delivered = sub.since();
		try {
			// Already subscribed. The dispatcher may be ahead of or behind this read.
			long high = writer.read(() -> reader.last(sub.id()));
			while (delivered < high) {
				checkOpen(socket);
				long from = delivered;
				for (var ball : writer.read(() -> reader.page(sub.id(), from, high))) {
					checkOpen(socket);
					send(socket, new Frame(ball.seq(), mapper.writeValueAsBytes(ball)));
					delivered = ball.seq();
				}
			}
			while (socket.isOpen()) {
				Frame next = channel.next(delivered);
				if (next == null) {
					break;
				}
				checkOpen(socket);
				send(socket, next);
				delivered = next.seq();
			}
		} catch (InterruptedException disconnected) {
			// Closed by the peer or the application.
		} catch (IOException | RuntimeException failure) {
			LoggerFactory.getLogger(LiveFeed.class).debug("Socket writer stopped", failure);
		} finally {
			unregister(socket.getId(), sub.id(), channel);
			try {
				if (socket.isOpen()) {
					socket.close(writer.cancellation == null ? RESUME : writer.cancellation);
				}
			} catch (IOException ignored) {
				// Transport already lost.
			}
		}
	}

	void send(WebSocketSession socket, Frame frame) throws IOException {
		socket.sendMessage(new TextMessage(frame.json()));
	}

	private static void checkOpen(WebSocketSession socket) throws InterruptedException {
		if (Thread.interrupted() || !socket.isOpen()) {
			throw new InterruptedException();
		}
	}

	private synchronized void unregister(String socket, String id, Channel channel) {
		writers.remove(socket);
		if (--channel.fans == 0) {
			retire(id, channel);
		}
	}

	@Override
	public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
		Writer writer;
		synchronized (this) {
			writer = writers.get(session.getId());
		}
		if (writer != null) {
			writer.cancel(status);
		}
	}

	@Override
	public void handleTransportError(WebSocketSession session, Throwable failure) {
		// The writer owns the close as well as the send, even on transport failure.
		afterConnectionClosed(session, CloseStatus.SERVER_ERROR);
	}

	@PreDestroy
	void stop() {
		List<Writer> active;
		synchronized (this) {
			stopping = true;
			active = List.copyOf(writers.values());
		}
		dispatcher.shutdown();
		active.forEach(writer -> writer.cancel(CloseStatus.GOING_AWAY));
		try {
			if (!dispatcher.awaitTermination(5, TimeUnit.SECONDS)) {
				LoggerFactory.getLogger(LiveFeed.class).warn("Live poll still running after shutdown timeout");
			}
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}
}
