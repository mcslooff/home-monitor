package nl.tufa.poc.bme680.remeha.domain.port;

import java.time.Instant;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyValidationFailure;

/** Logging boundary accepts only safe enums/counts/request times, never exceptions, IDs, secrets or bodies. */
public interface RemehaCollectionEvents {
	RemehaCollectionEvents NONE = new RemehaCollectionEvents() { };
	enum Phase { ADMISSION_OR_STATUS, AUTHENTICATION, DASHBOARD, ENERGY_PLAN, ENERGY_FETCH, PERSIST, RECORD_FAILURE }

	default void authenticationFailure(Phase phase, RemehaAuthFailure.Reason reason) { }
	default void collectionFailure(Phase phase, RemehaCollectionFailure.Reason reason) { }
	default void snapshotFailure(RemehaSnapshotFailure.Reason reason, boolean retrying) { }
	default void unexpectedFailure(Phase phase) { }
	default void energyValidation(Granularity granularity, Instant from, Instant to, Instant acceptedUntil, int rows,
			RemehaEnergyValidationFailure.Code code, int index, long distanceSeconds) { }
}
