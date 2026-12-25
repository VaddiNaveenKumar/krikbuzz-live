package com.krikbuzz.live;

import java.util.Map;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
public abstract class PostgresTestSupport {

	@Container
	protected static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	// Override both connections so local development settings cannot select the test database.
	protected static Map<String, String> databaseProperties() {
		return Map.of(
				"KRIKBUZZ_ADMIN_EMAIL", "",
				"KRIKBUZZ_ADMIN_PASSWORD", "",
				"krikbuzz.demo.enabled", "false",
				"spring.datasource.url", POSTGRES.getJdbcUrl(),
				"spring.datasource.username", POSTGRES.getUsername(),
				"spring.datasource.password", POSTGRES.getPassword(),
				"spring.flyway.url", POSTGRES.getJdbcUrl(),
				"spring.flyway.user", POSTGRES.getUsername(),
				"spring.flyway.password", POSTGRES.getPassword());
	}

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) {
		databaseProperties().forEach((name, value) -> registry.add(name, () -> value));
	}
}
