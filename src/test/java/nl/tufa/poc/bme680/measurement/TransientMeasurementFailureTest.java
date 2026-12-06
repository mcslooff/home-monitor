package nl.tufa.poc.bme680.measurement;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionSystemException;

import nl.tufa.poc.bme680.measurement.infrastructure.persistence.TransientMeasurementFailure;

class TransientMeasurementFailureTest {
	@Test
	void testOnlyConnectionDeadlockAndLockWaitFailuresAreRetryableIncludingCommitAndChainedCauses() {
		for (var cause : new SQLException[] {
				new SQLException("connection", "08006"), new SQLTransientConnectionException("pool exhausted"),
				new SQLException("deadlock", "40001", 1213), new SQLException("lock wait", "HY000", 1205)}) {
			assertTrue(TransientMeasurementFailure.isRetryable(new TransactionSystemException("commit", cause)));
		}
		var chain = new SQLException("wrapper");
		chain.setNextException(new SQLException("connection", "08001"));
		assertTrue(TransientMeasurementFailure.isRetryable(new RuntimeException(chain)));
		for (var cause : new SQLException[] {
				new SQLException("duplicate", "23000", 1062), new SQLException("missing table", "42S02", 1146),
				new SQLException("constraint", "23000", 4025), new SQLException("statement timeout", "70100", 1969),
				new SQLException("credentials", "28000", 1045)}) {
			assertFalse(TransientMeasurementFailure.isRetryable(new RuntimeException(cause)));
		}
		assertFalse(TransientMeasurementFailure.isRetryable(new IllegalArgumentException("invalid reading")));
		assertFalse(TransientMeasurementFailure.isRetryable(new TransactionSystemException("unknown commit failure")));
	}
}
