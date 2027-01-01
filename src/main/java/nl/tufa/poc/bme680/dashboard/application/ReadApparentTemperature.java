package nl.tufa.poc.bme680.dashboard.application;

import java.math.BigDecimal;
import java.util.List;

import nl.tufa.poc.bme680.dashboard.domain.model.ApparentTemperature;
import nl.tufa.poc.bme680.dashboard.domain.model.ApparentTemperature.Model;
import nl.tufa.poc.bme680.dashboard.domain.model.ApparentTemperature.Status;
import nl.tufa.poc.bme680.weather.domain.model.StoredWeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherSource;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;

/** Pure readmodel calculation from one already loaded source time, with no repository/provider dependency. */
public final class ReadApparentTemperature {
	private ReadApparentTemperature() { }

	public static ApparentTemperature.Value weather(StoredWeatherObservation stored) {
		if (stored == null) {
			return ApparentTemperature.unavailable(Model.OUTDOOR_SHADE, Status.MISSING_INPUT);
		}
		var observation = stored.observation();
		if (!WeatherSource.ROTTERDAM.equals(stored.source())
				|| !WeatherSource.ROTTERDAM.stationId().equals(observation.stationId())) {
			return ApparentTemperature.unavailable(Model.OUTDOOR_SHADE, Status.UNUSABLE_INPUT);
		}
		var parameters = List.of(WeatherParameter.ta, WeatherParameter.rh, WeatherParameter.ff);
		boolean missing = false;
		for (var parameter : parameters) {
			var value = observation.values().get(parameter);
			if (value == null || value.status() == WeatherValue.Status.MISSING_PARAMETER || value.status() == WeatherValue.Status.NULL_VALUE) {
				missing = true;
			} else if (value.status() != WeatherValue.Status.PRESENT || value.number() == null) {
				return ApparentTemperature.unavailable(Model.OUTDOOR_SHADE, Status.UNUSABLE_INPUT);
			}
		}
		if (missing) {
			return ApparentTemperature.unavailable(Model.OUTDOOR_SHADE, Status.MISSING_INPUT);
		}
		return ApparentTemperature.outdoorShade(number(stored, WeatherParameter.ta),
				number(stored, WeatherParameter.rh), number(stored, WeatherParameter.ff));
	}

	private static BigDecimal number(StoredWeatherObservation stored, WeatherParameter parameter) {
		return stored.observation().values().get(parameter).number();
	}
}
