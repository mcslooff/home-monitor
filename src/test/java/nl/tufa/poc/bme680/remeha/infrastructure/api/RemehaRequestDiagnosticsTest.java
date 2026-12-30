package nl.tufa.poc.bme680.remeha.infrastructure.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeoutException;

import javax.net.ssl.SSLException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;
import nl.tufa.poc.bme680.remeha.infrastructure.api.InvalidRemehaResponseException.Code;

/** Rejection/parse/transport diagnostics are policy-only; no failed network requests or provider probes. */
class RemehaRequestDiagnosticsTest {
	private static final String PRIVATE = "fixture-private-token-appliance-password";
	private static final Instant NOW = Instant.parse("2026-12-30T12:00:00Z");
	private final Logger logger = (Logger) LoggerFactory.getLogger(RemehaRequestDiagnostics.class);
	private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
	private Level originalLevel;

	@BeforeEach
	void start() {
		originalLevel = logger.getLevel();
		logger.setLevel(Level.WARN);
		logs.start();
		logger.addAppender(logs);
	}

	@AfterEach
	void close() {
		logger.detachAppender(logs);
		logger.setLevel(originalLevel);
		logs.stop();
	}

	@Test
	void testHttpStatusIsDistinctFromDecodeAndErrorMetadataIsAllowlisted() {
		var diagnostics = energy();
		diagnostics.headers(headers(404, "text/html; " + PRIVATE));
		var failure = new RemehaCollectionFailure(Reason.RESPONSE);
		diagnostics.failed(failure, RemehaRequestDiagnostics.Detail.HTTP_STATUS, 15000);
		diagnostics.failed(failure, RemehaRequestDiagnostics.Detail.HTTP_STATUS, 15000);
		assertEquals(1, logs.list.size());
		String text = messages();
		for (String expected : List.of("operation=ENERGY", "granularity=MONTHLY", "phase=HTTP", "detail=HTTP_STATUS",
				"http_status=404", "content_kind=HTML", "body_bytes=0", "budget_ms=15000", "request_from=")) {
			assertTrue(text.contains(expected), expected);
		}
		assertSafe(text);
	}

	@Test
	void testJsonFieldTypeFailurePreservesFieldAndShapeButNeverItsValue() {
		var diagnostics = energy();
		diagnostics.headers(headers(200, "application/json; " + PRIVATE));
		String payload = "{\"data\":[{\"timeStamp\":\"2026-12-30T00:00:00Z\",\"heatingEnergyConsumed\":\"" + PRIVATE + "\"}]}";
		diagnostics.bodyBytes(payload.length());
		var failure = assertThrows(InvalidRemehaResponseException.class,
				() -> new RemehaResponseReader().energy(payload.getBytes(StandardCharsets.UTF_8)));
		assertEquals(Code.NUMBER_TYPE, failure.code());
		diagnostics.decodeFailed(failure);
		String text = messages();
		for (String expected : List.of("phase=DECODE", "http_status=200", "detail=NUMBER_TYPE",
				"field=heatingEnergyConsumed", "kind=STRING")) {
			assertTrue(text.contains(expected), expected);
		}
		assertNull(failure.getCause());
		assertSafe(text + failure.getMessage());
	}

	@Test
	void testMalformedJsonTimestampAndStreamingConstraintsHaveSeparateCodes() {
		var reader = new RemehaResponseReader();
		List<String> payloads = List.of("{\"data\":" + PRIVATE + "}",
				"{\"data\":[{\"timeStamp\":\"" + PRIVATE + "\"}]}",
				"{\"data\":[],\"unknown\":\"" + "x".repeat(4097) + "\"}");
		List<Code> expected = List.of(Code.JSON_SYNTAX, Code.TIMESTAMP, Code.JSON_LIMIT);
		for (int i = 0; i < payloads.size(); i++) {
			String payload = payloads.get(i);
			var failure = assertThrows(InvalidRemehaResponseException.class,
					() -> reader.energy(payload.getBytes(StandardCharsets.UTF_8)));
			assertEquals(expected.get(i), failure.code());
			energy().decodeFailed(failure);
		}
		assertSafe(messages());
	}

	@Test
	void testUnknownCapabilityNameAndScalarValueAreNeverDiagnosticFields() {
		var failure = assertThrows(InvalidRemehaResponseException.class, () -> new RemehaResponseReader().dashboard(
				("{\"appliances\":[{\"applianceId\":\"" + PRIVATE + "\",\"capability" + PRIVATE + "\":\"" + PRIVATE + "\"}]}")
						.getBytes(StandardCharsets.UTF_8), NOW));
		assertEquals("CAPABILITY", failure.field());
		RemehaRequestDiagnostics.dashboard().decodeFailed(failure);
		assertTrue(messages().contains("detail=BOOLEAN_TYPE"));
		assertSafe(messages());
	}

	@Test
	void testStreamingLimitReportsBudgetAndCountWithoutLoggingByteContent() throws Exception {
		var diagnostics = energy();
		diagnostics.headers(headers(200, "application/json"));
		var subscriber = new RemehaHttpGet.LimitedBody(diagnostics);
		subscriber.onSubscribe(mock(Flow.Subscription.class));
		subscriber.onNext(List.of(ByteBuffer.wrap(new byte[1024 * 1024 + 1])));
		var failure = assertThrows(ExecutionException.class, () -> subscriber.getBody().toCompletableFuture().get());
		diagnostics.failed((RemehaCollectionFailure) failure.getCause(), RemehaRequestDiagnostics.Detail.BODY_LIMIT, 15000);
		assertTrue(messages().contains("detail=BODY_LIMIT"));
		assertTrue(messages().contains("body_bytes=1048577"));
		assertTrue(messages().contains("max_bytes=1048576"));
		assertSafe(messages());
	}

	@Test
	void testTransportCategoriesDoNotInspectOrLogPrivateExceptionMessages() {
		List<Exception> failures = List.of(new TimeoutException(PRIVATE), new UnknownHostException(PRIVATE),
				new ConnectException(PRIVATE), new SSLException(PRIVATE), new InterruptedException(PRIVATE));
		var expected = List.of(RemehaRequestDiagnostics.Detail.TIMEOUT, RemehaRequestDiagnostics.Detail.DNS,
				RemehaRequestDiagnostics.Detail.CONNECT, RemehaRequestDiagnostics.Detail.TLS, RemehaRequestDiagnostics.Detail.INTERRUPTED);
		for (int i = 0; i < failures.size(); i++) {
			var detail = RemehaRequestDiagnostics.transportDetail(new ExecutionException(failures.get(i)));
			assertEquals(expected.get(i), detail);
			energy().failed(new RemehaCollectionFailure(Reason.TRANSPORT), detail, 15000);
		}
		assertSafe(messages());
	}

	private RemehaRequestDiagnostics energy() {
		return RemehaRequestDiagnostics.energy(RemehaEnergyRequest.recent("fixture-source", PRIVATE, Granularity.MONTHLY, NOW));
	}

	private HttpResponse.ResponseInfo headers(int status, String contentType) {
		var info = mock(HttpResponse.ResponseInfo.class);
		when(info.statusCode()).thenReturn(status);
		when(info.headers()).thenReturn(HttpHeaders.of(Map.of("content-type", List.of(contentType)), (key, value) -> true));
		return info;
	}

	private String messages() {
		return logs.list.stream().map(ILoggingEvent::getFormattedMessage).collect(java.util.stream.Collectors.joining("\n"));
	}

	private void assertSafe(String text) {
		assertFalse(text.contains(PRIVATE));
		assertFalse(text.contains("https://"));
		assertFalse(text.contains("Authorization"));
		assertFalse(text.contains("Ocp-Apim"));
		assertTrue(logs.list.stream().allMatch(event -> event.getThrowableProxy() == null));
	}
}
