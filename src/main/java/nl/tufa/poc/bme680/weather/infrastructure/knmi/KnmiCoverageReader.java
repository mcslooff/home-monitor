package nl.tufa.poc.bme680.weather.infrastructure.knmi;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.StreamReadFeature;

import nl.tufa.poc.bme680.weather.domain.model.WeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue.Status;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadFailure;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadFailure.Reason;

/** Strict PointSeries decoding. Structural/metadata corruption rejects the response, not just a cell. */
final class KnmiCoverageReader {
	static final String STATION = "0-20000-0-06344";
	private static final Set<Integer> PRECIPITATION_CODES =
			Set.of(0, 40, 50, 55, 57, 60, 65, 67, 70, 75, 77, 78, 87, 89);
	private final JsonMapper mapper = JsonMapper.builder().enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
			.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

	List<WeatherObservation> read(byte[] bytes, Instant from, Instant to, Instant receivedAt) {
		try {
			return decode(mapper.readTree(bytes), from, to, receivedAt);
		} catch (RuntimeException ex) {
			// Jackson messages may contain source values. Never expose them or retain as a cause.
			throw new WeatherReadFailure(Reason.RESPONSE, null);
		}
	}

	private List<WeatherObservation> decode(JsonNode root, Instant from, Instant to, Instant receivedAt) {
		require("CoverageCollection".equals(root.path("type").asText()));
		require("PointSeries".equals(root.path("domainType").asText()));
		validateReferences(root.path("referencing"));
		var coverages = root.path("coverages");
		require(coverages.isArray() && coverages.size() <= 1);
		if (coverages.isEmpty()) {
			return List.of();
		}
		var coverage = coverages.get(0);
		require("Coverage".equals(coverage.path("type").asText()));
		require(STATION.equals(coverage.path("eumetnet:locationId").asText()));
		var domain = coverage.path("domain");
		require("Domain".equals(domain.path("type").asText()));
		require("PointSeries".equals(domain.path("domainType").asText()));
		var axes = domain.path("axes");
		require(axes.size() == 3);
		validateCoordinate(axes.path("x").path("values"), "4.4469");
		validateCoordinate(axes.path("y").path("values"), "51.9606");
		var times = axes.path("t").path("values");
		require(times.isArray() && times.size() <= 145);
		var instants = new ArrayList<Instant>();
		Instant previous = null;
		for (var time : times) {
			require(time.isTextual());
			var instant = Instant.parse(time.asText());
			require(previous == null || instant.isAfter(previous));
			// EDR can include the upper request boundary; locally exclude it below.
			require(!instant.isBefore(from) && !instant.isAfter(to));
			instants.add(instant);
			previous = instant;
		}
		var ranges = coverage.path("ranges");
		require(ranges.isObject());
		for (var parameter : WeatherParameter.values()) {
			var range = ranges.path(parameter.name());
			if (!range.isMissingNode()) {
				validateMetadata(root.path("parameters").path(parameter.name()), parameter);
				validateRange(range, times.size());
			}
		}
		var observations = new ArrayList<WeatherObservation>();
		for (int i = 0; i < instants.size(); i++) {
			if (!instants.get(i).isBefore(to)) {
				continue;
			}
			var values = new EnumMap<WeatherParameter, WeatherValue>(WeatherParameter.class);
			for (var parameter : WeatherParameter.values()) {
				var range = ranges.path(parameter.name());
				values.put(parameter, range.isMissingNode() ? new WeatherValue(null, Status.MISSING_PARAMETER)
						: value(range.path("values").get(i), parameter));
			}
			observations.add(new WeatherObservation(STATION, instants.get(i), receivedAt, values));
		}
		return List.copyOf(observations);
	}

	private void validateReferences(JsonNode references) {
		require(references.isArray());
		boolean spatial = false;
		boolean temporal = false;
		for (var reference : references) {
			var coordinates = reference.path("coordinates");
			var names = new HashSet<String>();
			for (var coordinate : coordinates) {
				names.add(coordinate.asText());
			}
			var system = reference.path("system");
			spatial |= names.equals(Set.of("x", "y"))
					&& "GeographicCRS".equals(system.path("type").asText())
					&& "http://www.opengis.net/def/crs/EPSG/0/4326".equals(system.path("id").asText());
			temporal |= names.equals(Set.of("t"))
					&& "TemporalRS".equals(system.path("type").asText())
					&& "Gregorian".equals(system.path("calendar").asText());
		}
		require(spatial && temporal);
	}

	private void validateCoordinate(JsonNode values, String expected) {
		require(values.isArray() && values.size() == 1 && values.get(0).isNumber());
		require(new BigDecimal(values.get(0).asText()).compareTo(new BigDecimal(expected)) == 0);
	}

	private void validateMetadata(JsonNode metadata, WeatherParameter parameter) {
		require(parameter.getUnit().equals(metadata.path("unit").path("symbol").path("value").asText()));
		require(parameter.getDuration().equals(metadata.path("measurementType").path("duration").asText()));
		require(parameter.getMethod().equals(metadata.path("measurementType").path("method").asText()));
	}

	private void validateRange(JsonNode range, int samples) {
		require("NdArray".equals(range.path("type").asText()));
		require("float".equals(range.path("dataType").asText())
				|| "integer".equals(range.path("dataType").asText()));
		var names = range.path("axisNames");
		var shape = range.path("shape");
		require(names.isArray() && shape.isArray() && names.size() == 3 && shape.size() == 3);
		var seen = new HashSet<String>();
		for (int i = 0; i < 3; i++) {
			String name = names.get(i).asText();
			require(Set.of("t", "x", "y").contains(name) && seen.add(name));
			require(shape.get(i).isIntegralNumber() && shape.get(i).canConvertToInt()
					&& shape.get(i).intValue() == ("t".equals(name) ? samples : 1));
		}
		// x/y are singleton axes: flattening yields the same t index in every axis order.
		require(range.path("values").isArray() && range.path("values").size() == samples);
	}

	private WeatherValue value(JsonNode node, WeatherParameter parameter) {
		if (node.isNull()) {
			return new WeatherValue(null, Status.NULL_VALUE);
		}
		if (!node.isNumber()) {
			return new WeatherValue(null, Status.INVALID);
		}
		BigDecimal number;
		try {
			number = new BigDecimal(node.asText());
		} catch (NumberFormatException ex) {
			return new WeatherValue(null, Status.INVALID);
		}
		var status = Status.PRESENT;
		switch (parameter) {
			case pwc -> {
				try {
					int code = number.intValueExact();
					status = PRECIPITATION_CODES.contains(code) ? Status.PRESENT : Status.UNKNOWN_CODE;
				} catch (ArithmeticException ex) {
					status = Status.INVALID;
				}
			}
			case dd -> {
				if (number.signum() < 0 || number.compareTo(BigDecimal.valueOf(360)) > 0) {
					status = Status.UNKNOWN_CODE;
				}
			}
			case rh -> status = between(number, 0, 100);
			case ss -> status = between(number, 0, 10);
			case dr -> status = between(number, 0, 600);
			case p0, pp -> status = number.signum() > 0 ? Status.PRESENT : Status.INVALID;
			case ff, gff, R1H, rg, vv -> status = number.signum() >= 0 ? Status.PRESENT : Status.INVALID;
			default -> { /* No invented temperature limits or clamping of negative radiation. */ }
		}
		return new WeatherValue(number, status);
	}

	private Status between(BigDecimal number, int min, int max) {
		return number.compareTo(BigDecimal.valueOf(min)) >= 0 && number.compareTo(BigDecimal.valueOf(max)) <= 0
				? Status.PRESENT : Status.INVALID;
	}

	private void require(boolean valid) {
		if (!valid) {
			throw new WeatherReadFailure(Reason.RESPONSE, null);
		}
	}
}
