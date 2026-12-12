package nl.tufa.poc.bme680;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class BrowserSmokeChecksTest {
	@Test
	void testCleanupCannotPublishSensitiveSuppressedExceptions() {
		var first = assertThrows(AssertionError.class, () -> BrowserSmokeChecks.run(
				BrowserSmokeChecks.Step.MQTT_ROTATE, () -> {
					throw new IllegalStateException("synthetic-private-browser-value");
				}));
		first.addSuppressed(new IllegalStateException("synthetic-private-browser-value"));
		var nested = assertThrows(AssertionError.class, () -> BrowserSmokeChecks.run(
				BrowserSmokeChecks.Step.CLEANUP, () -> {
					throw first;
				}));
		assertFalse(nested.getMessage().contains("synthetic-private-browser-value"));
		assertNull(nested.getCause());
		assertEquals(0, nested.getSuppressed().length);
	}

	@Test
	void testSensitiveDriverAndAssertionFailuresAreNotPublished() {
		for (boolean assertion : new boolean[]{false, true}) {
			var failure = assertThrows(AssertionError.class, () -> BrowserSmokeChecks.run(
					BrowserSmokeChecks.Step.HTTP_ACCOUNT, () -> {
						if (assertion) {
							throw new AssertionError("synthetic-private-browser-value");
						}
						throw new IllegalStateException("synthetic-private-browser-value");
					}));
			assertFalse(failure.getMessage().contains("synthetic-private-browser-value"));
			assertNull(failure.getCause());
			assertEquals(0, failure.getSuppressed().length);
		}
	}
}
