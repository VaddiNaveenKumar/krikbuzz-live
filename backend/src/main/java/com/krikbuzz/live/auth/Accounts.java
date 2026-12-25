package com.krikbuzz.live.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
class Accounts {
	record User(long id, String name, String email, String role) {}
	record Session(String token, User user) {}
	private record LoginRow(User user, String hash) {}

	private static final RowMapper<User> USER = (row, index) -> new User(row.getLong("id"),
			row.getString("name"), row.getString("email"), row.getString("role"));
	private static final Pattern EMAIL = Pattern.compile(
			"[a-z0-9!#$%&'*+/=?^_`{|}~-]+(?:\\.[a-z0-9!#$%&'*+/=?^_`{|}~-]+)*@"
			+ "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+");

	private final JdbcTemplate jdbc;
	private final TransactionTemplate transactions;
	private final PasswordEncoder encoder;
	private final Clock clock;
	private final SecureRandom random = new SecureRandom();
	private final String dummyHash;

	Accounts(JdbcTemplate jdbc, TransactionTemplate transactions, PasswordEncoder encoder, Clock clock) {
		this.jdbc = jdbc;
		this.transactions = transactions;
		this.encoder = encoder;
		this.clock = clock;
		dummyHash = encoder.encode(randomToken());
	}

	private static String email(String value) {
		String email = value.strip().toLowerCase(Locale.ROOT);
		if (email.length() > 254 || email.indexOf('@') > 64 || !EMAIL.matcher(email).matches()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		}
		return email;
	}

	private static void validatePassword(String password) {
		if (password.isBlank() || password.length() < 8 || password.length() > 128) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		}
	}

	Session signup(String address, String password, String displayName) {
		String email = email(address);
		String name = displayName.strip();
		if (name.isBlank() || name.length() > 80 || name.chars().anyMatch(Character::isISOControl)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		}
		validatePassword(password);
		String hash = encoder.encode(password);
		return transactions.execute(tx -> {
			var inserted = insert(email, name, hash, "fan");
			if (inserted.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT);
			return issue(inserted.getFirst());
		});
	}

	private List<User> insert(String email, String name, String hash, String role) {
		return jdbc.query("""
				INSERT INTO users(email, name, password_hash, role) VALUES (?, ?, ?, ?)
				ON CONFLICT ON CONSTRAINT users_email_unique DO NOTHING
				RETURNING id, name, email, role
				""", USER, email, name, hash, role);
	}

	Session login(String address, String password) {
		String email = email(address);
		validatePassword(password);
		var rows = jdbc.query("SELECT id, name, email, role, password_hash FROM users WHERE email = ?",
				(row, i) -> new LoginRow(USER.mapRow(row, i), row.getString("password_hash")), email);
		// Unknown accounts still pay for a password comparison.
		if (!encoder.matches(password, rows.isEmpty() ? dummyHash : rows.getFirst().hash()) || rows.isEmpty()) {
			throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
		}
		return issue(rows.getFirst().user());
	}

	void bootstrap(String address, String password) {
		if (address.isEmpty() && password.isEmpty()) return;
		if (address.isBlank() || password.isBlank()) {
			throw new IllegalStateException("Set both KRIKBUZZ_ADMIN_EMAIL and KRIKBUZZ_ADMIN_PASSWORD or neither");
		}
		String email = email(address);
		validatePassword(password);
		if (insert(email, "Administrator", encoder.encode(password), "admin").isEmpty()) {
			String role = jdbc.queryForObject("SELECT role FROM users WHERE email = ?", String.class, email);
			if (!"admin".equals(role)) throw new IllegalStateException("Admin bootstrap conflicts with a fan account");
		}
	}

	private String randomToken() {
		byte[] bytes = new byte[32];
		random.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	private static byte[] digest(String token) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
		} catch (NoSuchAlgorithmException impossible) {
			throw new IllegalStateException(impossible);
		}
	}

	private Session issue(User user) {
		String token = randomToken();
		var now = clock.instant();
		jdbc.update("INSERT INTO fan_sessions(token_digest, user_id, created_at, expires_at) VALUES (?, ?, ?, ?)",
				digest(token), user.id(), Timestamp.from(now), Timestamp.from(now.plus(Duration.ofHours(24))));
		return new Session(token, user);
	}

	User resolve(String token) {
		var rows = jdbc.query("""
				SELECT u.id, u.name, u.email, u.role FROM users u JOIN fan_sessions s ON s.user_id = u.id
				WHERE s.token_digest = ? AND s.expires_at > ?
				""", USER, digest(token), Timestamp.from(clock.instant()));
		return rows.isEmpty() ? null : rows.getFirst();
	}

	void logout(String token) {
		jdbc.update("DELETE FROM fan_sessions WHERE token_digest = ?", digest(token));
	}

	int purgeExpired() {
		return jdbc.update("DELETE FROM fan_sessions WHERE expires_at <= ?", Timestamp.from(clock.instant()));
	}
}
