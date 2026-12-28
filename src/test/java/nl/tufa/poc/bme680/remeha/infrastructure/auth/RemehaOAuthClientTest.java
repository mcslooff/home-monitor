package nl.tufa.poc.bme680.remeha.infrastructure.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure.Reason;

class RemehaOAuthClientTest {
	private static final Instant NOW = Instant.parse("2026-12-28T12:00:00Z");
	private HttpServer server;
	private ExecutorService executor;
	private RemehaOAuthClient client;
	private final AtomicInteger passwords = new AtomicInteger();
	private final AtomicInteger tokens = new AtomicInteger();
	private final CountDownLatch release = new CountDownLatch(1);
	private String state;
	private String challenge;
	private String selfStatus = "200";
	private String tokenBody = """
			{"token_type":"Bearer","access_token":"fixture-access","refresh_token":"fixture-new-refresh","expires_in":3600}
			""";
	private int tokenStatus = 200;
	private boolean stalledTokenBody;
	private boolean omitRefresh;

	@BeforeEach
	void start() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		executor = Executors.newVirtualThreadPerTaskExecutor();
		server.setExecutor(executor);
		server.createContext("/", this::handle);
		server.start();
		client = new RemehaOAuthClient(Clock.fixed(NOW, ZoneOffset.UTC),
				URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/tenant/"), Duration.ofSeconds(2));
	}

	@AfterEach
	void stop() {
		release.countDown();
		server.stop(0);
		executor.shutdownNow();
	}

	@Test
	void testLoginUsesSinglePasswordSubmissionPkceAndState() {
		var result = client.login("fixture@example.invalid", "fixture & password");
		assertEquals("fixture-access", result.accessToken());
		assertEquals(NOW.plusSeconds(3600), result.expiresAt());
		assertEquals(1, passwords.get());
		assertEquals(1, tokens.get());
		assertFalse(result.toString().contains("fixture-access"));
	}

	@Test
	void testInvalidCredentialsDoNotRetryOrRequestTokens() {
		selfStatus = "400";
		var failure = assertThrows(RemehaAuthFailure.class,
				() -> client.login("fixture@example.invalid", "fixture & password"));
		assertEquals(Reason.AUTHENTICATION, failure.reason());
		assertEquals(1, passwords.get());
		assertEquals(0, tokens.get());
		assertNull(failure.getCause());
	}

	@Test
	void testRefreshDoesNotUsePasswordAndRetainsUnrotatedRefreshToken() {
		omitRefresh = true;
		var result = client.refresh("fixture-old-refresh");
		assertEquals("fixture-old-refresh", result.refreshToken());
		assertEquals(0, passwords.get());
		assertEquals(1, tokens.get());
	}

	@Test
	void testRejectedRefreshIsTerminalEvenWhenErrorBodyStalls() {
		tokenStatus = 400;
		stalledTokenBody = true;
		var failure = assertThrows(RemehaAuthFailure.class, () -> client.refresh("fixture-old-refresh"));
		assertEquals(Reason.AUTHENTICATION, failure.reason());
		assertEquals(1, tokens.get());
		assertEquals(0, passwords.get());
		assertNull(failure.getCause());
	}

	@Test
	void testSuccessBodyTimeoutIsBoundedAndNeverRetries() {
		stalledTokenBody = true;
		var failure = assertThrows(RemehaAuthFailure.class, () -> client.refresh("fixture-old-refresh"));
		assertEquals(Reason.TRANSPORT, failure.reason());
		assertEquals(1, tokens.get());
		assertEquals(0, passwords.get());
	}

	@Test
	void testRemoteFailureAndMalformedTokensAreSafeAndSingleAttempt() {
		tokenStatus = 503;
		var failure = assertThrows(RemehaAuthFailure.class, () -> client.refresh("fixture-old-refresh"));
		assertEquals(Reason.REMOTE, failure.reason());
		assertEquals(1, tokens.get());
		tokenStatus = 200;
		tokenBody = "{\"access_token\":\"private-fixture-value\",\"expires_in\":3600}";
		var malformed = assertThrows(RemehaAuthFailure.class, () -> client.refresh("fixture-old-refresh"));
		assertEquals(Reason.RESPONSE, malformed.reason());
		assertFalse(malformed.getMessage().contains("private-fixture-value"));
		assertNull(malformed.getCause());
	}

	private void handle(HttpExchange exchange) throws java.io.IOException {
		try (exchange) {
			String path = exchange.getRequestURI().getPath();
			if (path.endsWith("/authorize")) {
				var params = parameters(exchange.getRequestURI().getRawQuery());
				state = params.get("state");
				challenge = params.get("code_challenge");
				assertEquals("S256", params.get("code_challenge_method"));
				exchange.getResponseHeaders().set("x-request-id", "fixture-request");
				exchange.getResponseHeaders().set("Set-Cookie", "x-ms-cpim-csrf=fixture-csrf; Path=/; HttpOnly");
				respond(exchange, 200, "");
			} else if (path.endsWith("/SelfAsserted")) {
				passwords.incrementAndGet();
				assertEquals("POST", exchange.getRequestMethod());
				var params = parameters(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
				assertEquals("fixture@example.invalid", params.get("signInName"));
				assertEquals("fixture & password", params.get("password"));
				assertEquals("fixture-csrf", exchange.getRequestHeaders().getFirst("x-csrf-token"));
				respond(exchange, 200, "{\"status\":\"" + selfStatus + "\"}");
			} else if (path.endsWith("/confirmed")) {
				exchange.getResponseHeaders().set("Location",
						"com.b2c.remehaapp://login-callback?code=fixture-code&state=" + state);
				exchange.sendResponseHeaders(302, -1);
			} else if (path.endsWith("/token")) {
				tokens.incrementAndGet();
				var params = parameters(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
				assertEquals("POST", exchange.getRequestMethod());
				if ("authorization_code".equals(params.get("grant_type"))) {
					assertEquals("fixture-code", params.get("code"));
					try {
						assertEquals(challenge, Base64.getUrlEncoder().withoutPadding().encodeToString(
								MessageDigest.getInstance("SHA-256").digest(
										params.get("code_verifier").getBytes(StandardCharsets.US_ASCII))));
					} catch (java.security.NoSuchAlgorithmException failure) {
						throw new AssertionError(failure);
					}
				} else {
					assertEquals("refresh_token", params.get("grant_type"));
					assertEquals("fixture-old-refresh", params.get("refresh_token"));
					assertFalse(params.containsKey("password"));
				}
				if (stalledTokenBody) {
					exchange.sendResponseHeaders(tokenStatus, 1000);
					exchange.getResponseBody().flush();
					try {
						release.await(5, TimeUnit.SECONDS);
					} catch (InterruptedException interrupted) {
						Thread.currentThread().interrupt();
					}
				} else {
					respond(exchange, tokenStatus, omitRefresh ? tokenBody.replace(
							"\"refresh_token\":\"fixture-new-refresh\",", "") : tokenBody);
				}
			} else {
				respond(exchange, 404, "");
			}
		}
	}

	private void respond(HttpExchange exchange, int status, String body) throws java.io.IOException {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
		exchange.getResponseBody().write(bytes);
	}

	private Map<String, String> parameters(String query) {
		var values = new HashMap<String, String>();
		for (String part : query.split("&")) {
			var pair = part.split("=", 2);
			assertTrue(pair.length == 2);
			values.put(URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
					URLDecoder.decode(pair[1], StandardCharsets.UTF_8));
		}
		return values;
	}
}
