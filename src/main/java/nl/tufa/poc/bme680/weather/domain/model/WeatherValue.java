package nl.tufa.poc.bme680.weather.domain.model;

import java.math.BigDecimal;

/** Unknown numeric codes are retained, never converted into angles or dry weather. */
public record WeatherValue(BigDecimal number, Status status) {
	public enum Status {
		PRESENT, MISSING_PARAMETER, NULL_VALUE, INVALID, UNKNOWN_CODE
	}
}
