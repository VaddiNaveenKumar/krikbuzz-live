package com.krikbuzz.live.feed;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import com.krikbuzz.live.persistence.DemoSimulator;
import com.krikbuzz.live.persistence.Feed;
import com.krikbuzz.live.persistence.FeedReader;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@RestController
class MatchController {
	private final FeedReader reader;
	private final ObjectMapper mapper;
	private final DemoSimulator simulator;

	MatchController(FeedReader reader, ObjectMapper mapper, DemoSimulator simulator) {
		this.reader = reader;
		this.mapper = mapper;
		this.simulator = simulator;
	}

	@PostMapping("/api/matches/{id}/simulate")
	Feed.Ball simulate(@PathVariable String id, @RequestBody(required = false) byte[] body) {
		if (!"demo".equals(id)) throw new NoSuchElementException();
		if (body != null && !new String(body, StandardCharsets.UTF_8).matches("\\s*\\{\\s*}\\s*")) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		}
		long seq = simulator.tick().seq();
		// A clock tick may already have committed a later event.
		return reader.page(id, seq - 1, seq).getFirst();
	}

	static long since(HttpServletRequest request) {
		String[] values = request.getParameterValues("since");
		if (values == null) {
			return 0;
		}
		if (values.length != 1 || !values[0].matches("[0-9]+")) {
			throw new NumberFormatException();
		}
		return Long.parseLong(values[0]);
	}

	@GetMapping("/api/matches")
	Map<String, List<Feed.Match>> matches() {
		return Map.of("matches", reader.matches());
	}

	@GetMapping("/api/matches/{id}/balls")
	void balls(@PathVariable String id, HttpServletRequest request, HttpServletResponse response) throws IOException {
		long cursor = since(request);
		long through = reader.last(id);
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		try (var json = mapper.createGenerator(response.getOutputStream())) {
			json.writeStartObject().writeName("balls").writeStartArray();
			while (cursor < through) {
				var page = reader.page(id, cursor, through);
				for (var ball : page) {
					json.writePOJO(ball);
				}
				cursor = page.getLast().seq();
			}
			json.writeEndArray().writeEndObject();
		}
	}

	@ExceptionHandler(NumberFormatException.class)
	@ResponseStatus(HttpStatus.BAD_REQUEST)
	void invalidCursor() {}

	@ExceptionHandler(NoSuchElementException.class)
	@ResponseStatus(HttpStatus.NOT_FOUND)
	void unknownMatch() {}
}
