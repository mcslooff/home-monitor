package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Stream;

import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;

/** Presentation of the stored dd and mean ff; never a new measurement or freshness signal. */
public final class WindIndicationView {
	private static final List<String> COMPASS = List.of(
			"N", "NNO", "NO", "ONO", "O", "OZO", "ZO", "ZZO",
			"Z", "ZZW", "ZW", "WZW", "W", "WNW", "NW", "NNW");
	private static final List<String> DIRECTIONS = List.of(
			"Noord", "Noordnoordoost", "Noordoost", "Oostnoordoost", "Oost", "Oostzuidoost", "Zuidoost", "Zuidzuidoost",
			"Zuid", "Zuidzuidwest", "Zuidwest", "Westzuidwest", "West", "Westnoordwest", "Noordwest", "Noordnoordwest");
	private static final BigDecimal FIRST_BOUNDARY = new BigDecimal("11.25");
	private static final BigDecimal SECTOR = new BigDecimal("22.5");
	private static final BigDecimal FULL_CIRCLE = new BigDecimal("360");
	// Published lower bounds, continuous half-open bands, with no display rounding.
	private static final List<BigDecimal> BEAUFORT = Stream.of(
			"0.3", "1.6", "3.4", "5.5", "8.0", "10.8", "13.9", "17.2", "20.8", "24.5", "28.5", "32.7")
			.map(BigDecimal::new).toList();

	private WindIndicationView() { }

	public record Indication(String text, String meaning) { }

	public static Indication direction(WeatherValue value) {
		if (!present(value) || value.number().signum() < 0 || value.number().compareTo(FULL_CIRCLE) > 0) return null;
		// Equivalent to floor((dd + 11.25) / 22.5) modulo 16, using exact comparisons.
		var boundary = FIRST_BOUNDARY;
		for (int index = 0; index < COMPASS.size(); index++, boundary = boundary.add(SECTOR)) {
			if (value.number().compareTo(boundary) < 0) return compass(index);
		}
		return compass(0);
	}

	public static Indication beaufort(WeatherValue value) {
		if (!present(value) || value.number().signum() < 0) return null;
		int force = 0;
		while (force < BEAUFORT.size() && value.number().compareTo(BEAUFORT.get(force)) >= 0) force++;
		return new Indication(force + " bft", "Windkracht " + force + " Beaufort");
	}

	private static Indication compass(int index) {
		return new Indication(COMPASS.get(index), DIRECTIONS.get(index));
	}

	private static boolean present(WeatherValue value) {
		return value != null && value.status() == WeatherValue.Status.PRESENT && value.number() != null;
	}
}
