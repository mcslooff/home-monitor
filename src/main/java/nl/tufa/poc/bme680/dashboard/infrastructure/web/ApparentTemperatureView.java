package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.math.RoundingMode;

import nl.tufa.poc.bme680.dashboard.domain.model.ApparentTemperature;

/** Formatting only; the application readmodel supplies the unrounded indication and its status. */
public record ApparentTemperatureView(String value, boolean available, String reason, String model) {
	public static ApparentTemperatureView from(ApparentTemperature.Value indication) {
		return new ApparentTemperatureView(indication.available()
				? indication.celsius().setScale(1, RoundingMode.HALF_EVEN).toPlainString().replace('.', ',') : "—",
				indication.available(), switch (indication.status()) {
					case AVAILABLE -> "Modelindicatie, geen temperatuurmeting";
					case MISSING_INPUT -> "Benodigde invoer ontbreekt";
					case UNUSABLE_INPUT -> "Benodigde invoer is onbruikbaar";
					case OUTSIDE_DISPLAY_RANGE -> "Buiten project-weergavebereik";
				}, indication.model().version());
	}
}
