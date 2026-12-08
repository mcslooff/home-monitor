package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import nl.tufa.poc.bme680.identity.application.MqttManagementException;
import nl.tufa.poc.bme680.identity.infrastructure.web.MqttFormNonces;

class MqttFormNoncesTest {
	@Test
	void testTokensAreBoundedBoundToSessionAndActionAndConsumedEvenOnMismatch() {
		var nonces = new MqttFormNonces();
		var session = new MockHttpSession();
		var first = nonces.issue(session, "credentials:1");
		for (int index = 0; index < 32; index++) {
			nonces.issue(session, "delete:1");
		}
		assertThrows(MqttManagementException.class, () -> nonces.consume(session, first, "credentials:1"));
		var token = nonces.issue(session, "credentials:1");
		assertThrows(MqttManagementException.class, () -> nonces.consume(new MockHttpSession(), token, "credentials:1"));
		assertThrows(MqttManagementException.class, () -> nonces.consume(session, token, "credentials:2"));
		assertThrows(MqttManagementException.class, () -> nonces.consume(session, token, "credentials:1"));
	}

	@Test
	void testConcurrentSubmissionCanConsumeOnlyOnce() throws Exception {
		var nonces = new MqttFormNonces();
		var session = new MockHttpSession();
		var token = nonces.issue(session, "devices:unit:unit");
		var start = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(2)) {
			var a = executor.submit(() -> consume(nonces, session, token, start));
			var b = executor.submit(() -> consume(nonces, session, token, start));
			start.countDown();
			assertTrue(a.get(5, TimeUnit.SECONDS) ^ b.get(5, TimeUnit.SECONDS));
		}
	}

	private boolean consume(MqttFormNonces nonces, MockHttpSession session, String token, CountDownLatch start)
			throws InterruptedException {
		start.await();
		try {
			nonces.consume(session, token, "devices:unit:unit");
			return true;
		} catch (MqttManagementException exception) {
			assertEquals(MqttManagementException.Reason.CONFLICT, exception.reason());
			return false;
		}
	}
}
