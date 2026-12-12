package com.roost;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Starts the whole application on a real port, against a real PostgreSQL, and
 * checks the uptime endpoint the way a monitor would call it: with no token.
 */
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "spring.sql.init.mode=never")
@Testcontainers
class HealthEndpointTest {

	@Container
	@ServiceConnection
	static PostgreSQLContainer<?> postgres =
			new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

	@LocalServerPort
	int port;

	private HttpResponse<String> get(String path) throws Exception {
		HttpRequest request = HttpRequest
				.newBuilder(URI.create("http://localhost:" + port + path))
				.GET()
				.build();
		return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
	}

	@Test
	void healthIsPublicAndReportsUp() throws Exception {
		HttpResponse<String> response = get("/actuator/health");

		assertEquals(200, response.statusCode());
		assertTrue(response.body().contains("\"status\":\"UP\""), response.body());
	}

	@Test
	void healthReportsNoDetails() throws Exception {
		HttpResponse<String> response = get("/actuator/health");

		// Details would name the database and disk, which a public endpoint must not do.
		assertFalse(response.body().contains("components"), response.body());
		assertFalse(response.body().contains("postgres"), response.body());
	}

	@Test
	void otherActuatorEndpointsAreNotReachable() throws Exception {
		for (String path : List.of("env", "beans", "mappings", "configprops", "heapdump", "metrics")) {
			HttpResponse<String> response = get("/actuator/" + path);

			assertNotEquals(200, response.statusCode(), "/actuator/" + path + " must not be exposed");
		}
	}
}
