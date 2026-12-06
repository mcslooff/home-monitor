package nl.tufa.poc.bme680.measurement.application;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.StoreResult;

/** Synchronous: the repository owns the commit boundary; no memory-only success. */
@RequiredArgsConstructor
public class StoreMeasurement {
	private final MeasurementRepository repository;

	public StoreResult store(Measurement measurement) {
		try {
			return java.util.Objects.requireNonNull(repository.store(measurement));
		} catch (RuntimeException exception) {
			throw new MeasurementStorageException(exception);
		}
	}
}
