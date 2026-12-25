package com.krikbuzz.live.feed;

import java.util.Map;
import java.util.NoSuchElementException;

import com.krikbuzz.live.persistence.FeedReader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;

@Configuration
@ConditionalOnWebApplication
@EnableWebSocket
class SocketConfig implements WebSocketConfigurer, HandshakeInterceptor {
	private final LiveFeed feed;
	private final FeedReader reader;
	private final String[] origins;

	SocketConfig(LiveFeed feed, FeedReader reader, @Value("${krikbuzz.allowed-origins}") String[] origins) {
		this.feed = feed;
		this.reader = reader;
		this.origins = origins;
	}

	@Override
	public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
		registry.addHandler(feed, "/ws").setAllowedOrigins(origins).addInterceptors(this);
	}

	record Subscription(String id, long since, long checkedThrough) {}

	@Override
	public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
			WebSocketHandler handler, Map<String, Object> attributes) {
		var servlet = ((ServletServerHttpRequest) request).getServletRequest();
		var ids = servlet.getParameterValues("matchId");
		if (ids == null || ids.length != 1 || ids[0].isBlank() || ids[0].contains("\0")) {
			response.setStatusCode(HttpStatus.BAD_REQUEST);
			return false;
		}
		try {
			long since = MatchController.since(servlet);
			long last = reader.last(ids[0]);
			if (since > last) {
				response.setStatusCode(HttpStatus.CONFLICT);
				return false;
			}
			attributes.put("subscription", new Subscription(ids[0], since, last));
			return true;
		} catch (NumberFormatException invalid) {
			response.setStatusCode(HttpStatus.BAD_REQUEST);
		} catch (NoSuchElementException unknown) {
			response.setStatusCode(HttpStatus.NOT_FOUND);
		}
		return false;
	}

	@Override
	public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
			WebSocketHandler handler, Exception failure) {}
}
