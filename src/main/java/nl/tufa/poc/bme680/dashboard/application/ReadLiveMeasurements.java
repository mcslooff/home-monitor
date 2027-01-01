package nl.tufa.poc.bme680.dashboard.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import nl.tufa.poc.bme680.dashboard.domain.model.ApparentTemperature;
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
	private final Set<String> indoorSensorIds;

	public ReadLiveMeasurements(ReadMeasurements measurements, Clock clock, Duration staleAfter) {
		this(measurements, clock, staleAfter, Set.of());
	}

	public ReadLiveMeasurements(ReadMeasurements measurements, Clock clock, Duration staleAfter, Set<String> indoorSensorIds) {
		this.measurements = Objects.requireNonNull(measurements);
		this.clock = Objects.requireNonNull(clock);
		if (staleAfter == null || staleAfter.isZero() || staleAfter.isNegative()) {
			throw new IllegalArgumentException("Dashboard stale duration must be positive");
		}
		this.staleAfter = staleAfter;
		this.iaq = new ReadIaq(measurements);
		this.indoorSensorIds = Set.copyOf(indoorSensorIds);
		if (this.indoorSensorIds.stream().anyMatch(id -> !id.matches("[A-Za-z0-9_-]{1,64}"))) {
			throw new IllegalArgumentException("Indoor sensor selection must contain valid device IDs");
		}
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
				row.calculated() == null ? AirProperties.builder().build() : row.calculated(), iaqValue,
				indoorSensorIds.contains(row.deviceId()) ? ApparentTemperature.indoor(row.temperature(), row.humidity()) : null);
	}

	public record Reading(Measurement measurement, Duration age, boolean stale, boolean future, AirProperties calculated,
			IndicativeIaq.Value iaq, ApparentTemperature.Value apparentTemperature) {
		public Reading(Measurement measurement, Duration age, boolean stale, boolean future, AirProperties calculated, IndicativeIaq.Value iaq) {
			this(measurement, age, stale, future, calculated, iaq, null);
		}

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
