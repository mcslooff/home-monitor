package nl.tufa.poc.bme680.measurement.application;

/** Separate from the 200000-sample history-page budget; never render as a storage failure. */
public class MeasurementAggregationLimitException extends RuntimeException {
	public MeasurementAggregationLimitException() {
		super("Measurement aggregation exceeds 50000 samples; select a shorter window");
	}
}
