package nl.tufa.poc.bme680.remeha.infrastructure.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;

/** Rejection, payload limits and retry policy are tested without network attempts. */
class RemehaHttpDashboardClientTest {
	private static final Instant NOW = Instant.parse("2026-12-29T14:00:00Z");

	@Test
	void testStatusPolicyHasNoImplicitRefreshOrRedirect() {
		RemehaHttpDashboardClient.check(200, null, NOW);
		for (int status : List.of(401, 403)) {
			assertEquals(Reason.AUTHENTICATION, failure(status, null).reason());
		}
		for (int status : List.of(301, 302, 307, 400, 404, 204)) {
			assertEquals(Reason.RESPONSE, failure(status, null).reason());
		}
		assertEquals(Reason.REMOTE, failure(503, null).reason());
		assertEquals(Reason.RATE_LIMIT, failure(429, "120").reason());
		assertEquals(NOW.plusSeconds(120), failure(429, "120").retryAt());
	}

	@Test
	void testRetryAfterDeltaDateMalformedPastAndVeryLargeValues() {
		assertEquals(NOW.plusSeconds(3600), RemehaRetryAfter.parse("3600", NOW));
		assertEquals(NOW.plusSeconds(3600), RemehaRetryAfter.parse("Tue, 29 Dec 2026 15:00:00 GMT", NOW));
		assertTrue(RemehaRetryAfter.parse("Tue, 29 Dec 2026 13:00:00 GMT", NOW).isBefore(NOW));
		assertEquals(Instant.ofEpochMilli(Long.MAX_VALUE), RemehaRetryAfter.parse("999999999999999999", NOW));
		for (String invalid : List.of("-1", "1.5", "tomorrow", "x".repeat(129))) {
			assertNull(RemehaRetryAfter.parse(invalid, NOW));
		}
		assertNull(RemehaRetryAfter.parse(null, NOW));
	}

	@Test
	void testStreamingByteLimitCancelsBeforeForwardingOversizedChunk() {
		var subscriber = new RemehaHttpDashboardClient.LimitedBody();
		var subscription = mock(Flow.Subscription.class);
		subscriber.onSubscribe(subscription);
		subscriber.onNext(List.of(ByteBuffer.wrap(new byte[1024 * 1024])));
		subscriber.onNext(List.of(ByteBuffer.wrap(new byte[1])));
		subscriber.onComplete();
		verify(subscription).cancel();
		var failure = assertThrows(ExecutionException.class, () -> subscriber.getBody().toCompletableFuture().get());
		assertTrue(failure.getCause() instanceof RemehaCollectionFailure);
		assertEquals(Reason.RESPONSE, ((RemehaCollectionFailure) failure.getCause()).reason());
		assertNull(failure.getCause().getCause());
	}

	private RemehaCollectionFailure failure(int status, String retryAfter) {
		var failure = assertThrows(RemehaCollectionFailure.class,
				() -> RemehaHttpDashboardClient.check(status, retryAfter, NOW));
		assertNull(failure.getCause());
		return failure;
	}
}
