package nl.tufa.poc.bme680.measurement.domain.model;

import java.util.List;

public record MeasurementHistoryPage(List<Measurement> measurements, MeasurementHistoryCursor nextCursor) {
	public MeasurementHistoryPage {
		measurements = List.copyOf(measurements);
	}
}
