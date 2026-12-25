package com.krikbuzz.live.health;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import com.krikbuzz.live.PostgresTestSupport;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT;

@SpringBootTest(webEnvironment = RANDOM_PORT)
class HealthContractTest extends PostgresTestSupport {

	@LocalServerPort
	private int port;

	@Test
	void healthReturnsOnlyOkStatusAsJsonWithoutAuthentication() throws Exception {
		URI uri = URI.create("http://localhost:" + port + "/api/health");
		HttpRequest request = HttpRequest.newBuilder(uri).GET().build();
		HttpResponse<String> response = HttpClient.newHttpClient()
				.send(request, HttpResponse.BodyHandlers.ofString());

		assertEquals(200, response.statusCode());
		String contentType = response.headers().firstValue("Content-Type").orElseThrow();
		assertTrue(MediaType.APPLICATION_JSON.equalsTypeAndSubtype(MediaType.parseMediaType(contentType)), contentType);
		JSONAssert.assertEquals("{\"status\":\"ok\"}", response.body(), JSONCompareMode.STRICT);
	}
}
