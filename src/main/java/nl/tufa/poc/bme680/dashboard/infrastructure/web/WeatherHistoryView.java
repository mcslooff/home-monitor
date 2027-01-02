package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import nl.tufa.poc.bme680.dashboard.application.ReadWeather.History;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue.Status;

public record WeatherHistoryView(WeatherField field, String from, String to, String fromLabel, String toLabel, List<Row> rows,
		List<Point> points, String minimum, String maximum, boolean categorical, String trailingGap) {
	public record Row(String measuredAt, String value, String receivedAt, String gap) { }
	public record Point(String x, String y) { }

	public static WeatherHistoryView from(History history) {
		var field = WeatherField.of(history.parameter());
		var rows = new ArrayList<Row>();
		var numeric = history.observations().stream().map(row -> row.observation().values().get(history.parameter()))
				.filter(value -> plottable(history.parameter(), value)).map(WeatherValue::number).toList();
		var minimum = numeric.stream().min(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
		var maximum = numeric.stream().max(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
		var span = maximum.subtract(minimum, MathContext.DECIMAL64);
		var points = new ArrayList<Point>();
		Instant expected = ceiling(history.from());
		double seconds = history.to().getEpochSecond() - history.from().getEpochSecond();
		for (var stored : history.observations()) {
			var observation = stored.observation();
			var value = observation.values().get(history.parameter());
			String gap = observation.measuredAt().isAfter(expected) ? gap(expected, observation.measuredAt()) : null;
			rows.add(new Row(WeatherView.time(observation.measuredAt()), field.display(value),
					WeatherView.time(stored.fieldReceivedAt().get(history.parameter())), gap));
			if (plottable(history.parameter(), value)) {
				double x = 130 + (observation.measuredAt().getEpochSecond() - history.from().getEpochSecond()) / seconds * 730;
				double fraction = span.signum() == 0 ? 0.5
						: value.number().subtract(minimum, MathContext.DECIMAL64).divide(span, MathContext.DECIMAL64).doubleValue();
				points.add(new Point(Double.toString(x), Double.toString(260 - fraction * 230)));
			}
			expected = observation.measuredAt().plusSeconds(600);
		}
		return new WeatherHistoryView(field, history.from().toString(), history.to().toString(),
				WeatherView.time(history.from()), WeatherView.time(history.to()), List.copyOf(rows),
				List.copyOf(points), minimum.toString(), maximum.toString(), history.parameter() == WeatherParameter.pwc,
				expected.isBefore(history.to()) ? gap(expected, history.to()) : null);
	}

	private static boolean plottable(WeatherParameter parameter, WeatherValue value) {
		if (parameter == WeatherParameter.pwc || value == null || value.status() != Status.PRESENT || value.number() == null
				|| Math.abs((long) value.number().scale()) > 1000) {
			return false;
		}
		return parameter != WeatherParameter.dd || value.number().signum() >= 0 && value.number().compareTo(BigDecimal.valueOf(360)) <= 0;
	}

	private static Instant ceiling(Instant value) {
		Instant floor = Instant.ofEpochSecond(Math.floorDiv(value.getEpochSecond(), 600) * 600);
		return value.equals(floor) ? floor : floor.plusSeconds(600);
	}

	private static String gap(Instant from, Instant to) {
		return "Meetgat: geen stationswaarneming van " + WeatherView.time(from) + " tot " + WeatherView.time(to) + " (exclusief)";
	}
}
