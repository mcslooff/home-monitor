package nl.tufa.poc.bme680.weather.infrastructure.persistence;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;

import tools.jackson.databind.json.JsonMapper;

import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue.Status;

/** Numeric strings in JSON preserve exact decimal tokens without a fixed SQL scale. */
final class WeatherSnapshotCodec {
	private final JsonMapper mapper = JsonMapper.builder().build();

	String encode(Map<WeatherParameter, WeatherValue> values, Map<WeatherParameter, Instant> receipts) {
		var root = mapper.createObjectNode();
		for (var parameter : WeatherParameter.values()) {
			var value = values.get(parameter);
			var field = root.putObject(parameter.name());
			field.put("status", value.status().name());
			if (value.number() == null) {
				field.putNull("number");
			} else {
				field.put("number", value.number().toString());
			}
			field.put("unit", parameter.getUnit());
			field.put("duration", parameter.getDuration());
			field.put("method", parameter.getMethod());
			field.put("receivedAt", receipts.get(parameter).toString());
		}
		var json = mapper.writeValueAsString(root);
		if (json.getBytes(StandardCharsets.UTF_8).length > 65535) {
			throw new IllegalArgumentException("Weather snapshot exceeds storage limit");
		}
		return json;
	}

	Snapshot decode(String json) {
		var root = mapper.readTree(json);
		if (root.size() != WeatherParameter.values().length) {
			throw new IllegalStateException("Weather snapshot contract mismatch");
		}
		var values = new EnumMap<WeatherParameter, WeatherValue>(WeatherParameter.class);
		var receipts = new EnumMap<WeatherParameter, Instant>(WeatherParameter.class);
		for (var parameter : WeatherParameter.values()) {
			var field = root.path(parameter.name());
			if (!parameter.getUnit().equals(field.path("unit").asText())
					|| !parameter.getDuration().equals(field.path("duration").asText())
					|| !parameter.getMethod().equals(field.path("method").asText())) {
				throw new IllegalStateException("Weather snapshot metadata mismatch");
			}
			var number = field.path("number");
			values.put(parameter, new WeatherValue(number.isNull() ? null : new BigDecimal(number.asText()),
					Status.valueOf(field.path("status").asText())));
			receipts.put(parameter, Instant.parse(field.path("receivedAt").asText()));
		}
		return new Snapshot(Map.copyOf(values), Map.copyOf(receipts));
	}

	record Snapshot(Map<WeatherParameter, WeatherValue> values, Map<WeatherParameter, Instant> receipts) {
	}
}
