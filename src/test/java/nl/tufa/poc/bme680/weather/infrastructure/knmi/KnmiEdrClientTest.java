package nl.tufa.poc.bme680.weather.infrastructure.knmi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import nl.tufa.poc.bme680.weather.domain.model.WeatherObservation;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadFailure;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadFailure.Reason;

class KnmiEdrClientTest {
	@TempDir
	Path directory;
	private HttpServer server;
	private KnmiEdrClient client;
	private Path key;
	private final MutableClock clock = new MutableClock();
	private final AtomicInteger calls = new AtomicInteger();
	private volatile int status = 200;
	private volatile byte[] body;
	private volatile String retryAfter;
	private volatile String contentType = "application/prs.coverage+json";
	private volatile String requestQuery;
	private volatile String authorization;
	private volatile String agent;
	private volatile CountDownLatch gate;
	private volatile boolean delayBody;
	private final CountDownLatch entered = new CountDownLatch(1);

	@BeforeEach
	void setup() throws IOException {
		key = directory.resolve("test-key");
		Files.writeString(key, "synthetic-test-key\n");
		body = KnmiCoverageReaderTest.fixture();
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/observations", exchange -> {
			calls.incrementAndGet();
			requestQuery = exchange.getRequestURI().getRawQuery();
			authorization = exchange.getRequestHeaders().getFirst("Authorization");
			agent = exchange.getRequestHeaders().getFirst("User-Agent");
			entered.countDown();
			try {
				if (retryAfter != null) {
					exchange.getResponseHeaders().set("Retry-After", retryAfter);
				}
				exchange.getResponseHeaders().set("Content-Type", contentType);
				exchange.getResponseHeaders().set("Location", "/must-not-follow");
				if (delayBody) {
					exchange.sendResponseHeaders(status, body.length);
				}
				if (gate != null) {
					gate.await(5, TimeUnit.SECONDS);
				}
				if (!delayBody) {
					exchange.sendResponseHeaders(status, body.length);
				}
				exchange.getResponseBody().write(body);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			} catch (IOException ex) {
				// Cancellation/size-limit tests intentionally close the local response.
			} finally {
				exchange.close();
			}
		});
		server.start();
		client = newClient(true, key, Duration.ofSeconds(2));
	}

	@AfterEach
	void cleanup() {
		if (gate != null) {
			gate.countDown();
		}
		client.close();
		server.stop(0);
	}

	@Test
	void testOneRequestContainsAllFieldsAndNoCredentialInUrl() {
		assertEquals(2, read().size());
		assertEquals(1, calls.get());
		assertEquals("synthetic-test-key", authorization);
		assertEquals("home-monitor/KNMI-EDR", agent);
		String query = URLDecoder.decode(requestQuery, StandardCharsets.UTF_8);
		assertTrue(query.contains("datetime=2026-01-01T00:00:00Z/2026-01-01T00:20:00Z"));
		assertTrue(query.contains("parameter-name=dd,ff,ta,rh,p0,pp,R1H,rg,dr,td,gff,ss,qg,tg,vv,pwc"));
		assertFalse(query.contains("synthetic-test-key"));
		assertEquals("https", KnmiEdrClient.DEFAULT_ENDPOINT.getScheme());
		assertEquals("api.dataplatform.knmi.nl", KnmiEdrClient.DEFAULT_ENDPOINT.getHost());
	}

	@Test
	void testThreeMinuteSpacingLimitsAllAttemptsToTwentyPerHour() {
		for (int i = 0; i < 20; i++) {
			read();
			assertEquals(Reason.PAUSED, assertThrows(WeatherReadFailure.class, this::read).getReason());
			clock.advance(Duration.ofMinutes(3));
		}
		assertEquals(20, calls.get());
		clock.advance(Duration.ofMinutes(-1));
		assertEquals(Reason.PAUSED, assertThrows(WeatherReadFailure.class, this::read).getReason());
		assertEquals(20, calls.get());
	}

	@Test
	void testForwardWallClockJumpDoesNotBypassMonotonicSpacing() {
		read();
		clock.now = clock.now.plusSeconds(86400);
		assertEquals(Reason.PAUSED, assertThrows(WeatherReadFailure.class, this::read).getReason());
		assertEquals(1, calls.get());
		clock.advance(Duration.ofMinutes(10));
		read();
		assertEquals(2, calls.get());
	}

	@Test
	void testBackoffGrowsWithoutInternalRetryAndResetsAfterSuccess() {
		status = 503;
		for (int minutes : new int[] {20, 40, 80}) {
			Instant now = clock.instant();
			var failure = assertThrows(WeatherReadFailure.class, this::read);
			assertEquals(Reason.REMOTE, failure.getReason());
			assertEquals(503, failure.getHttpStatus());
			assertEquals(now.plusSeconds(minutes * 60L), failure.getRetryAt());
			assertEquals(Reason.PAUSED, assertThrows(WeatherReadFailure.class, this::read).getReason());
			clock.advance(Duration.ofMinutes(minutes));
		}
		assertEquals(3, calls.get());
		status = 200;
		read();
		clock.advance(Duration.ofMinutes(10));
		status = 503;
		assertEquals(clock.instant().plusSeconds(1200), assertThrows(WeatherReadFailure.class, this::read).getRetryAt());
		assertEquals(5, calls.get());
	}

	@Test
	void testRetryAfterSecondsAndHttpDateOverrideShorterLocalBackoff() {
		status = 429;
		retryAfter = "7200";
		assertEquals(clock.instant().plusSeconds(7200), assertThrows(WeatherReadFailure.class, this::read).getRetryAt());
		assertEquals(1, calls.get());
		clock.advance(Duration.ofHours(2));
		Instant later = clock.instant().plusSeconds(10800);
		retryAfter = DateTimeFormatter.RFC_1123_DATE_TIME.format(later.atZone(ZoneOffset.UTC));
		assertEquals(later, assertThrows(WeatherReadFailure.class, this::read).getRetryAt());
		clock.advance(Duration.ofHours(3));
		retryAfter = "99999999999999999999999999999999999999999";
		assertEquals(Instant.MAX, assertThrows(WeatherReadFailure.class, this::read).getRetryAt());
	}

	@Test
	void testInvalidRetryAfterNeverCausesImmediateRetry() {
		status = 429;
		retryAfter = "invalid";
		assertEquals(clock.instant().plusSeconds(1200), assertThrows(WeatherReadFailure.class, this::read).getRetryAt());
		assertEquals(Reason.PAUSED, assertThrows(WeatherReadFailure.class, this::read).getReason());
		assertEquals(1, calls.get());
	}

	@Test
	void testRetryAfterAppliesWithoutWaitingForErrorBody() {
		status = 429;
		retryAfter = "7200";
		gate = new CountDownLatch(1);
		delayBody = true;
		try {
			var failure = assertThrows(WeatherReadFailure.class, this::read);
			assertEquals(Reason.REMOTE, failure.getReason());
			assertEquals(clock.instant().plusSeconds(7200), failure.getRetryAt());
		} finally {
			gate.countDown();
		}
		assertEquals(1, calls.get());
	}

	@Test
	void testUnexpectedContentTypeIsNotParsedAsSuccessfulData() {
		contentType = "text/html";
		assertEquals(Reason.RESPONSE, assertThrows(WeatherReadFailure.class, this::read).getReason());
		assertEquals(Reason.PAUSED, assertThrows(WeatherReadFailure.class, this::read).getReason());
		assertEquals(1, calls.get());
	}

	@Test
	void testAuthenticationStopsFurtherAttemptsAndDoesNotExposePayload() {
		status = 401;
		body = "synthetic-test-key private-response".getBytes(StandardCharsets.UTF_8);
		var failure = assertThrows(WeatherReadFailure.class, this::read);
		assertEquals(Reason.AUTHENTICATION, failure.getReason());
		assertEquals(401, failure.getHttpStatus());
		assertEquals("Weather read unavailable: AUTHENTICATION", failure.getMessage());
		assertNull(failure.getCause());
		clock.advance(Duration.ofDays(1));
		assertEquals(Reason.AUTHENTICATION, assertThrows(WeatherReadFailure.class, this::read).getReason());
		assertEquals(1, calls.get());
	}

	@Test
	void testHttpStatusIsRetainedWithoutResponseBodyOrRequestDetails() {
		status = 406;
		body = "private-provider-response".getBytes(StandardCharsets.UTF_8);
		var failure = assertThrows(WeatherReadFailure.class, this::read);
		assertEquals(Reason.REMOTE, failure.getReason());
		assertEquals(406, failure.getHttpStatus());
		assertEquals("Weather read unavailable: REMOTE", failure.getMessage());
		assertNull(failure.getCause());
		assertEquals(1, calls.get());
	}

	@Test
	void testRedirectIsNotFollowed() {
		status = 302;
		assertEquals(Reason.REMOTE, assertThrows(WeatherReadFailure.class, this::read).getReason());
		assertEquals(1, calls.get());
	}

	@Test
	void testDisabledMissingSecretAndInvalidWindowMakeNoRequests() {
		try (var disabled = newClient(false, key, Duration.ofSeconds(2));
				var unconfigured = newClient(true, null, Duration.ofSeconds(2));
				var missing = newClient(true, directory.resolve("absent"), Duration.ofSeconds(2))) {
			assertEquals(Reason.DISABLED, assertThrows(WeatherReadFailure.class,
					() -> disabled.read(KnmiCoverageReaderTest.FROM, KnmiCoverageReaderTest.TO)).getReason());
			assertEquals(Reason.UNCONFIGURED, assertThrows(WeatherReadFailure.class,
					() -> unconfigured.read(KnmiCoverageReaderTest.FROM, KnmiCoverageReaderTest.TO)).getReason());
			assertEquals(Reason.UNCONFIGURED, assertThrows(WeatherReadFailure.class,
					() -> missing.read(KnmiCoverageReaderTest.FROM, KnmiCoverageReaderTest.TO)).getReason());
			assertEquals(Reason.WINDOW, assertThrows(WeatherReadFailure.class,
					() -> client.read(KnmiCoverageReaderTest.FROM, KnmiCoverageReaderTest.FROM.plusSeconds(86401))).getReason());
		}
		assertEquals(0, calls.get());
	}

	@Test
	void testMalformedAndOversizedSecretNeverReachNetwork() throws IOException {
		Files.writeString(key, "synthetic\ninvalid");
		var failure = assertThrows(WeatherReadFailure.class, this::read);
		assertEquals(Reason.UNCONFIGURED, failure.getReason());
		assertNull(failure.getCause());
		Files.writeString(key, "x".repeat(4097));
		assertEquals(Reason.UNCONFIGURED, assertThrows(WeatherReadFailure.class, this::read).getReason());
		assertEquals(0, calls.get());
	}

	@Test
	void testBodyLimitAndMalformedBodyAreSafeFailuresWithBackoff() {
		body = new byte[KnmiEdrClient.MAX_BYTES + 1];
		assertEquals(Reason.TRANSPORT, assertThrows(WeatherReadFailure.class, this::read).getReason());
		assertEquals(Reason.PAUSED, assertThrows(WeatherReadFailure.class, this::read).getReason());
		assertEquals(1, calls.get());
		clock.advance(Duration.ofMinutes(20));
		body = "private-malformed-response".getBytes(StandardCharsets.UTF_8);
		var failure = assertThrows(WeatherReadFailure.class, this::read);
		assertEquals(Reason.RESPONSE, failure.getReason());
		assertNull(failure.getCause());
		assertFalse(failure.toString().contains("private"));
	}

	@Test
	void testConcurrentCallIsRejectedWithoutQueueOrSecondRequest() throws Exception {
		gate = new CountDownLatch(1);
		var first = CompletableFuture.supplyAsync(this::read);
		try {
			assertTrue(entered.await(2, TimeUnit.SECONDS));
			assertEquals(Reason.BUSY, assertThrows(WeatherReadFailure.class, this::read).getReason());
		} finally {
			gate.countDown();
		}
		assertEquals(2, first.get(3, TimeUnit.SECONDS).size());
		assertEquals(1, calls.get());
	}

	@Test
	void testOverallDeadlineCancelsSlowRequestAndReservesBackoff() throws Exception {
		gate = new CountDownLatch(1);
		delayBody = true;
		try (var shortDeadline = newClient(true, key, Duration.ofMillis(200))) {
			var failure = assertThrows(WeatherReadFailure.class,
					() -> shortDeadline.read(KnmiCoverageReaderTest.FROM, KnmiCoverageReaderTest.TO));
			assertEquals(Reason.TRANSPORT, failure.getReason());
			assertEquals(clock.instant().plusSeconds(1200), failure.getRetryAt());
			assertEquals(Reason.PAUSED, assertThrows(WeatherReadFailure.class,
					() -> shortDeadline.read(KnmiCoverageReaderTest.FROM, KnmiCoverageReaderTest.TO)).getReason());
		} finally {
			gate.countDown();
		}
	}

	@Test
	void testSpringConfigurationDefaultsToDisabledWithoutSecretOrCalls() {
		try (var context = new AnnotationConfigApplicationContext()) {
			// Prove defaults independently of operator environment; never use a real secret in tests.
			context.getEnvironment().getPropertySources().remove("systemEnvironment");
			context.getEnvironment().getPropertySources().remove("systemProperties");
			context.register(KnmiConfiguration.class);
			context.refresh();
			var configured = context.getBean(KnmiEdrClient.class);
			assertEquals(Reason.DISABLED, assertThrows(WeatherReadFailure.class,
					() -> configured.read(KnmiCoverageReaderTest.FROM, KnmiCoverageReaderTest.TO)).getReason());
		}
		assertEquals(0, calls.get());
	}

	private List<WeatherObservation> read() {
		return client.read(KnmiCoverageReaderTest.FROM, KnmiCoverageReaderTest.TO);
	}

	private KnmiEdrClient newClient(boolean enabled, Path file, Duration timeout) {
		return new KnmiEdrClient(enabled, file, clock, HttpClient.newBuilder()
				.connectTimeout(Duration.ofSeconds(1)).followRedirects(HttpClient.Redirect.NEVER).build(),
				URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/observations"), timeout, () -> clock.ticks);
	}

	private static final class MutableClock extends Clock {
		private Instant now = Instant.parse("2026-01-01T01:00:00Z");
		private long ticks;

		void advance(Duration duration) {
			now = now.plus(duration);
			ticks += duration.toNanos();
		}

		@Override
		public Instant instant() {
			return now;
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			if (!ZoneOffset.UTC.equals(zone)) {
				throw new IllegalArgumentException("Only UTC is used by this fixture");
			}
			return this;
		}
	}
}
