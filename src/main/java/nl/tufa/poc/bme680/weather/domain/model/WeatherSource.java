package nl.tufa.poc.bme680.weather.domain.model;

import java.math.BigDecimal;

public record WeatherSource(String provider, String collection, String stationId, String name,
		BigDecimal latitude, BigDecimal longitude, int contractVersion) {
	public static final WeatherSource ROTTERDAM = new WeatherSource("KNMI",
			"10-minute-in-situ-meteorological-observations", "0-20000-0-06344", "Rotterdam Airport",
			new BigDecimal("51.960600"), new BigDecimal("4.446900"), 1);
}
