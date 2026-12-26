package com.krikbuzz.live.feed;

import java.security.Principal;
import java.util.Map;
import java.util.NoSuchElementException;

import com.krikbuzz.live.persistence.Predictions;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/matches/{id}")
class PredictionController {
	private final Predictions predictions;

	PredictionController(Predictions predictions) {
		this.predictions = predictions;
	}

	@GetMapping("/leaderboard")
	Predictions.Board leaderboard(@PathVariable String id) {
		return predictions.leaderboard(id);
	}

	@GetMapping("/prediction-target")
	Predictions.Target target(@PathVariable String id) {
		return predictions.target(id);
	}

	@GetMapping("/predictions")
	Predictions.State mine(@PathVariable String id, Principal principal) {
		return predictions.mine(id, Long.parseLong(principal.getName()));
	}

	@PostMapping("/predictions")
	Predictions.Pick submit(@PathVariable String id, Principal principal, @RequestBody JsonNode body,
			HttpServletRequest request) {
		if (body.size() != 3 || !body.path("innings").isInt() || !body.path("over").isInt()
				|| !body.path("bucket").isString()) throw new IllegalArgumentException();
		return predictions.submit(id, Long.parseLong(principal.getName()), body.get("innings").asInt(),
				body.get("over").asInt(), body.get("bucket").asString(), expectedOccurrence(request));
	}

	private static Long expectedOccurrence(HttpServletRequest request) {
		// Binding directly to an optional Long conflates a present blank with an omitted guard.
		var headers = request.getHeaders("X-Expected-Occurrence");
		if (!headers.hasMoreElements()) return null;
		String value = headers.nextElement();
		if (headers.hasMoreElements() || !value.matches("[0-9]+")) throw new IllegalArgumentException();
		return Long.valueOf(value);
	}

	@ExceptionHandler(Predictions.Conflict.class)
	@ResponseStatus(HttpStatus.CONFLICT)
	Map<String, String> conflict(Predictions.Conflict exception) {
		return Map.of("error", exception.getMessage());
	}

	@ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class})
	@ResponseStatus(HttpStatus.BAD_REQUEST)
	Map<String, String> invalid() {
		return Map.of("error", "invalid_prediction");
	}

	@ExceptionHandler(NoSuchElementException.class)
	@ResponseStatus(HttpStatus.NOT_FOUND)
	Map<String, String> missing() {
		return Map.of("error", "unknown_match");
	}
}
