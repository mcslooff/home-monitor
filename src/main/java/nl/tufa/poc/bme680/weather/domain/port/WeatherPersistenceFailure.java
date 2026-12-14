package nl.tufa.poc.bme680.weather.domain.port;

/** SQL/driver causes may contain observation values; never expose them through this port. */
public final class WeatherPersistenceFailure extends RuntimeException {
	public WeatherPersistenceFailure() {
		super("Weather storage unavailable");
	}
}
