package nl.tufa.poc.bme680.remeha.infrastructure.persistence;

import java.sql.SQLException;

import lombok.extern.slf4j.Slf4j;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure;

/** SQL state/vendor code are enough for permission, missing-table, constraint and timeout diagnosis; never log SQL/messages. */
@Slf4j
final class RemehaPersistenceDiagnostics {
	enum Operation { SETTINGS_READ, SETTINGS_WRITE, AUTH_TRANSACTION, COLLECTION_TRANSACTION, SNAPSHOT_WRITE, SNAPSHOT_REPLAY, SNAPSHOT_READ,
		ENERGY_WRITE, ENERGY_READ, ENERGY_ENCODE, ENERGY_DECODE, SNAPSHOT_ENCODE, SNAPSHOT_DECODE }

	private RemehaPersistenceDiagnostics() { }

	static void failed(Operation operation, Throwable failure) {
		String state = "NONE";
		int vendorCode = 0;
		String kind = "UNKNOWN";
		String reason = failure instanceof RemehaSnapshotFailure safe ? safe.reason().name()
				: failure instanceof RemehaCollectionFailure safe ? safe.reason().name()
				: failure instanceof RemehaAuthFailure safe ? safe.reason().name() : "NONE";
		for (int depth = 0; failure != null && depth < 8; depth++, failure = failure.getCause()) {
			if (failure instanceof SQLException sql) {
				String candidate = sql.getSQLState();
				state = candidate != null && candidate.matches("[A-Z0-9]{5}") ? candidate : "UNKNOWN";
				vendorCode = sql.getErrorCode();
				kind = failure instanceof java.sql.SQLTimeoutException ? "TIMEOUT"
						: state.startsWith("08") ? "CONNECTION" : state.startsWith("23") ? "CONSTRAINT" : "SQL";
				break;
			}
			if (failure instanceof IllegalArgumentException) {
				kind = "DOMAIN_VALIDATION";
			}
		}
		log.warn("Remeha persistence event=failed operation={} kind={} reason={} sql_state={} vendor_code={}",
				operation, kind, reason, state, vendorCode);
	}
}
