package nl.tufa.poc.bme680.weather.domain.model;

import lombok.Getter;

/** Approved KNMI EDR short names; unit/interval changes require contract review. */
@Getter
public enum WeatherParameter {
	dd("°", "-PT10M", "mean"),
	ff("m/s", "-PT10M", "mean"),
	ta("°C", "-PT1M", "mean"),
	rh("%", "-PT1M", "mean"),
	p0("hPa", "-PT1M", "mean"),
	pp("hPa", "-PT1M", "mean"),
	R1H("mm", "-PT1H", "sum"),
	rg("mm/h", "-PT10M", "mean"),
	dr("s", "-PT10M", "N/A"),
	td("°C", "-PT1M", "mean"),
	gff("m/s", "-PT10M", "maximum"),
	ss("min", "-PT10M", "sum"),
	qg("W/m²", "-PT10M", "mean"),
	tg("°C", "-PT1M", "mean"),
	vv("m", "-PT10M", "mean"),
	pwc("一", "-PT10M", "maximum");

	private final String unit;
	private final String duration;
	private final String method;

	WeatherParameter(String unit, String duration, String method) {
		this.unit = unit;
		this.duration = duration;
		this.method = method;
	}
}
