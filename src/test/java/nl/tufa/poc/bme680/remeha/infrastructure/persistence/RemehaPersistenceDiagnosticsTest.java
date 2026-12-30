package nl.tufa.poc.bme680.remeha.infrastructure.persistence;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.core.read.ListAppender;
import ch.qos.logback.classic.spi.ILoggingEvent;

class RemehaPersistenceDiagnosticsTest {
	@Test
	void testSqlStateAndVendorCodeSurviveWrappingWithoutSqlSecretsOrStacktrace() {
		var logger = (Logger) LoggerFactory.getLogger(RemehaPersistenceDiagnostics.class);
		var original = logger.getLevel();
		var logs = new ListAppender<ILoggingEvent>();
		logger.setLevel(Level.WARN);
		logs.start();
		logger.addAppender(logs);
		try {
			var cause = new SQLException("SELECT fixture-private-token FROM private-table", "42000", 1142);
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.ENERGY_WRITE,
					new IllegalStateException("fixture-private-password", cause));
			var event = logs.list.getFirst();
			String text = event.getFormattedMessage();
			assertTrue(text.contains("operation=ENERGY_WRITE"));
			assertTrue(text.contains("sql_state=42000"));
			assertTrue(text.contains("vendor_code=1142"));
			assertFalse(text.contains("private"));
			assertFalse(text.contains("SELECT"));
			assertNull(event.getThrowableProxy());
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.ENERGY_READ,
					new SQLException("fixture-private-message", "fixture-private-state", 1));
			assertTrue(logs.list.getLast().getFormattedMessage().contains("sql_state=UNKNOWN"));
			assertFalse(logs.list.getLast().getFormattedMessage().contains("fixture-private"));
		} finally {
			logger.detachAppender(logs);
			logger.setLevel(original);
			logs.stop();
		}
	}
}
