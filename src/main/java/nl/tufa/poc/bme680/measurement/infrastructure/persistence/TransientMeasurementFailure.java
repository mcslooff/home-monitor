package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Retry only connection failures, deadlocks, and lock-wait timeouts, never arbitrary DB errors. */
public final class TransientMeasurementFailure {
	private TransientMeasurementFailure() {
	}

	public static boolean isRetryable(RuntimeException exception) {
		Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		for (Throwable cause = exception; cause != null && visited.add(cause); cause = cause.getCause()) {
			if (cause instanceof SQLException sql) {
				Set<SQLException> chained = Collections.newSetFromMap(new IdentityHashMap<>());
				for (; sql != null && chained.add(sql); sql = sql.getNextException()) {
					String state = sql.getSQLState();
					if (sql instanceof SQLTransientConnectionException
							|| (state != null && state.startsWith("08"))
							|| sql.getErrorCode() == 1205 || sql.getErrorCode() == 1213) {
						return true;
					}
				}
			}
		}
		return false;
	}
}
