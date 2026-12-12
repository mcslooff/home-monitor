package nl.tufa.poc.bme680.measurement.domain.model;

import java.util.List;

/** Each source is represented by its latest complete measurement, not credentials. */
public record MeasurementSourcePage(List<Measurement> sources, String nextAfter) {
	public MeasurementSourcePage {
		sources = List.copyOf(sources);
	}
}
