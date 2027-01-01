package nl.tufa.poc.bme680.dashboard.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.model.AirProperties;
import nl.tufa.poc.bme680.measurement.domain.model.IndicativeIaq;

/** Presentation-independent freshness, using one clock reading per successful read. */
public class ReadLiveMeasurements {
	private final ReadMeasurements measurements;
	private final Clock clock;
	private final Duration staleAfter;
	private final ReadIaq iaq;

	public ReadLiveMeasurements(ReadMeasurements measurements, Clock clock, Duration staleAfter) {
		this.measurements = Objects.requireNonNull(measurements);
		this.clock = Objects.requireNonNull(clock);
		if (staleAfter == null || staleAfter.isZero() || staleAfter.isNegative()) {
			throw new IllegalArgumentException("Dashboard stale duration must be positive");
		}
		this.staleAfter = staleAfter;
		this.iaq = new ReadIaq(measurements);
	}

	public Page sources(String after) {
		Instant now = clock.instant();
		var page = measurements.sources(after);
		var values = iaq.read(page.sources(), now);
		return new Page(page.sources().stream().map(row -> describe(row, now, values.get(row.deviceId()))).toList(), page.nextAfter(), now);
	}

	public Page source(String deviceId) {
		Instant now = clock.instant();
		var row = measurements.latest(deviceId);
		return new Page(List.of(describe(row, now, iaq.read(List.of(row), now).get(deviceId))), null, now);
	}

	private Reading describe(Measurement row, Instant now, IndicativeIaq.Value iaqValue) {
		boolean future = row.measuredAt().isAfter(now);
		Duration age = future ? Duration.ZERO : Duration.between(row.measuredAt(), now);
		return new Reading(row, age, age.compareTo(staleAfter) > 0, future,
				row.calculated() == null ? AirProperties.builder().build() : row.calculated(), iaqValue);
	}

	public record Reading(Measurement measurement, Duration age, boolean stale, boolean future, AirProperties calculated, IndicativeIaq.Value iaq) {
		public Reading(Measurement measurement, Duration age, boolean stale, boolean future, AirProperties calculated) {
			this(measurement, age, stale, future, calculated, IndicativeIaq.evaluate(calculated, future, null, false));
		}
	}

	public record Page(List<Reading> readings, String nextAfter, Instant calculatedAt) {
		public Page {
			readings = List.copyOf(readings);
		}
	}
}
