package nl.tufa.poc.bme680.weather.domain.port;

/** Framework-free validation error, kept distinct from database/availability failures. */
public final class InvalidWeatherInputException extends RuntimeException {
	public InvalidWeatherInputException(String message) {
		super(message);
	}
}
