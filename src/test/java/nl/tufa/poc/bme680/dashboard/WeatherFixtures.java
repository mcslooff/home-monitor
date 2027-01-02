package nl.tufa.poc.bme680.dashboard;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumMap;

import nl.tufa.poc.bme680.weather.domain.model.StoredWeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherSource;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue.Status;

public final class WeatherFixtures {
	private WeatherFixtures() { }

	public static StoredWeatherObservation windRow(Instant measuredAt, String direction, String speed) {
		var stored = apparentRow(measuredAt);
		var values = new EnumMap<>(stored.observation().values());
		values.put(WeatherParameter.dd, new WeatherValue(new BigDecimal(direction), Status.PRESENT));
		values.put(WeatherParameter.ff, new WeatherValue(new BigDecimal(speed), Status.PRESENT));
		return new StoredWeatherObservation(stored.source(), new WeatherObservation(stored.source().stationId(),
				measuredAt, stored.observation().receivedAt(), values), null, stored.fieldReceivedAt());
	}

	public static StoredWeatherObservation apparentRow(Instant measuredAt) {
		var stored = row(measuredAt);
		var values = new EnumMap<>(stored.observation().values());
		values.put(WeatherParameter.ta, new WeatherValue(new BigDecimal("5"), Status.PRESENT));
		values.put(WeatherParameter.rh, new WeatherValue(new BigDecimal("80"), Status.PRESENT));
		values.put(WeatherParameter.ff, new WeatherValue(new BigDecimal("5"), Status.PRESENT));
		values.put(WeatherParameter.gff, new WeatherValue(new BigDecimal("19"), Status.PRESENT));
		return new StoredWeatherObservation(stored.source(), new WeatherObservation(stored.source().stationId(),
				measuredAt, stored.observation().receivedAt(), values), null, stored.fieldReceivedAt());
	}

	public static StoredWeatherObservation row(Instant measuredAt) {
		var values = new EnumMap<WeatherParameter, WeatherValue>(WeatherParameter.class);
		var receipts = new EnumMap<WeatherParameter, Instant>(WeatherParameter.class);
		for (var parameter : WeatherParameter.values()) {
			values.put(parameter, new WeatherValue(new BigDecimal("21.125"), Status.PRESENT));
			receipts.put(parameter, measuredAt.plusSeconds(200));
		}
		values.put(WeatherParameter.dd, new WeatherValue(BigDecimal.ZERO, Status.PRESENT));
		values.put(WeatherParameter.ff, new WeatherValue(BigDecimal.ZERO, Status.PRESENT));
		values.put(WeatherParameter.R1H, new WeatherValue(BigDecimal.ZERO, Status.PRESENT));
		values.put(WeatherParameter.pwc, new WeatherValue(new BigDecimal("87"), Status.PRESENT));
		values.put(WeatherParameter.rh, new WeatherValue(null, Status.NULL_VALUE));
		values.put(WeatherParameter.qg, new WeatherValue(null, Status.MISSING_PARAMETER));
		values.put(WeatherParameter.vv, new WeatherValue(new BigDecimal("-1"), Status.INVALID));
		return new StoredWeatherObservation(WeatherSource.ROTTERDAM,
				new WeatherObservation(WeatherSource.ROTTERDAM.stationId(), measuredAt, measuredAt.plusSeconds(200), values),
				null, receipts);
	}
}
