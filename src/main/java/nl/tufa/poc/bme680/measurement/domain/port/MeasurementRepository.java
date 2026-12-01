package nl.tufa.poc.bme680.measurement.domain.port;

import java.time.Instant;
import java.util.Optional;

import nl.tufa.poc.bme680.measurement.domain.model.Measurement;

public interface MeasurementRepository {
	/**
	 * Owns its transaction and returns only after commit or a fresh committed-row
	 * lookup. Storage/commit failures propagate, never masquerading as a result.
	 * A caller's surrounding transaction cannot undo a successful store.
	 */
	StoreResult store(Measurement measurement);

	Optional<Measurement> find(String deviceId, Instant measuredAt);

	enum StoreResult {
		STORED, DUPLICATE, CONFLICT
	}
}
