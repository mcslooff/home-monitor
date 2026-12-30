package nl.tufa.poc.bme680.remeha.infrastructure;

import java.time.Instant;

import lombok.extern.slf4j.Slf4j;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyValidationFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionEvents;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure;

@Slf4j
public final class Slf4jRemehaCollectionEvents implements RemehaCollectionEvents {
	@Override
	public void authenticationFailure(Phase phase, RemehaAuthFailure.Reason reason) {
		switch (reason) {
			case BUSY, STALE, DISABLED -> log.debug("Remeha collection event=deferred phase={} reason={}", phase, reason);
			default -> log.warn("Remeha collection event=failed phase={} reason={}", phase, reason);
		}
	}

	@Override
	public void collectionFailure(Phase phase, RemehaCollectionFailure.Reason reason) {
		log.warn("Remeha collection event=failed phase={} reason={}", phase, reason);
	}

	@Override
	public void snapshotFailure(RemehaSnapshotFailure.Reason reason, boolean retrying) {
		log.warn("Remeha collection event=storage_failure phase=PERSIST reason={} retrying={}", reason, retrying);
	}

	@Override
	public void unexpectedFailure(Phase phase) {
		log.error("Remeha collection event=unexpected_failure phase={} detail=UNEXPECTED_RUNTIME_FAILURE", phase);
	}

	@Override
	public void energyValidation(Granularity granularity, Instant from, Instant to, Instant acceptedUntil, int rows,
			RemehaEnergyValidationFailure.Code code, int index, long distanceSeconds) {
		log.warn("Remeha energy event=validation_failed granularity={} detail={} request_from={} request_to={} "
						+ "accepted_until_exclusive={} rows={} max_rows=64 period_index={} outside_window_seconds={} margin_hours=36",
				granularity, code, from, to, acceptedUntil, rows, index, distanceSeconds);
	}
}
