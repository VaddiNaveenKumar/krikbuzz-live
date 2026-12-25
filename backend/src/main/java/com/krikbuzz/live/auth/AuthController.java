package com.krikbuzz.live.auth;

import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/auth")
class AuthController {
	// Require actual JSON strings. Jackson otherwise coerces numeric credentials.
	record Signup(JsonNode email, JsonNode password, JsonNode name) {}
	record Login(JsonNode email, JsonNode password) {}
	record Failure(String error) {}

	private final Accounts accounts;

	AuthController(Accounts accounts) {
		this.accounts = accounts;
	}

	private static String text(JsonNode field) {
		if (field == null || !field.isString()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		return field.asString();
	}

	@PostMapping("/signup")
	ResponseEntity<Accounts.Session> signup(@RequestBody Signup request) {
		var session = accounts.signup(text(request.email()), text(request.password()), text(request.name()));
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(session);
	}

	@PostMapping("/login")
	ResponseEntity<Accounts.Session> login(@RequestBody Login request) {
		var session = accounts.login(text(request.email()), text(request.password()));
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(session);
	}

	@PostMapping("/logout")
	ResponseEntity<Void> logout(BearerTokenAuthentication authentication) {
		accounts.logout(authentication.getToken().getTokenValue());
		return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
	}

	@ExceptionHandler(DataAccessException.class)
	ResponseEntity<Failure> unavailable() {
		return ResponseEntity.internalServerError().cacheControl(CacheControl.noStore())
				.body(new Failure("Account service unavailable"));
	}

	@ExceptionHandler({ResponseStatusException.class, HttpMessageNotReadableException.class})
	ResponseEntity<Failure> failure(Exception exception) {
		int status = exception instanceof ResponseStatusException error ? error.getStatusCode().value() : 400;
		String message = switch (status) {
			case 401 -> "Invalid email or password";
			case 409 -> "Email already registered";
			default -> "Invalid account details";
		};
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(new Failure(message));
	}
}
