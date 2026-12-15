package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.math.BigDecimal;
import java.math.RoundingMode;

import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue.Status;

/** Approved presentation contract only; stored values remain unchanged. */
public record WeatherField(String key, String label, String unit, String meaning) {
	public static WeatherField of(WeatherParameter parameter) {
		String label = switch (parameter) {
			case dd -> "Windrichting";
			case ff -> "Windsnelheid";
			case ta -> "Temperatuur";
			case rh -> "Relatieve vochtigheid";
			case p0 -> "Luchtdruk — station";
			case pp -> "Luchtdruk — zeeniveau";
			case R1H -> "Neerslag afgelopen uur";
			case rg -> "Neerslagintensiteit";
			case dr -> "Neerslagduur";
			case td -> "Dauwpunt";
			case gff -> "Windstoot";
			case ss -> "Zonneschijnduur";
			case qg -> "Globale zonnestraling";
			case tg -> "Temperatuur op 10 cm";
			case vv -> "Horizontaal zicht";
			case pwc -> "Neerslagtype";
		};
		String meaning = switch (parameter) {
			case dd -> "Richting waaruit wind komt; maximaal voorgaande 10 min, met MD. Bijzondere windcodes onbevestigd.";
			case ff -> "Gemiddelde op referentiehoogte 10 m; maximaal voorgaande 10 min, met MD.";
			case gff -> "Maximum op referentiehoogte 10 m; maximaal voorgaande 10 min, met MD.";
			case ta, rh, td -> "Gemiddelde afgelopen minuut, op 1,50 m.";
			case p0 -> "Gemiddelde afgelopen minuut op stationsniveau.";
			case pp -> "Gemiddelde afgelopen minuut herleid naar gemiddeld zeeniveau; niet QNH.";
			case R1H -> "Voortschrijdende uurhoeveelheid; geen kalenderuurtotaal. Overlappende waarden niet optellen.";
			case rg -> "Gemiddelde afgelopen 10 min uit regenmeter; geen ogenblikkelijke intensiteit.";
			case dr -> "Duur binnen afgelopen 10 min uit regenmeter; detectiedrempel volgens KNMI >0,05 mm.";
			case ss -> "Duur binnen afgelopen 10 min.";
			case qg -> "Gemiddelde afgelopen 10 min; geen energiehoeveelheid.";
			case tg -> "Gemiddelde afgelopen minuut op 10 cm boven de grond; geen bodemtemperatuur.";
			case vv -> "Gemiddelde afgelopen 10 min.";
			case pwc -> "Gecorrigeerde maximumcode afgelopen 10 min; geen numerieke meetas.";
		};
		return new WeatherField(parameter.name(), label,
				parameter == WeatherParameter.pwc ? "code" : parameter == WeatherParameter.rg ? "mm/uur" : parameter.getUnit(), meaning);
	}

	public String display(WeatherValue value) {
		if (value == null || value.status() == Status.MISSING_PARAMETER) {
			return "Niet beschikbaar — parameter ontbreekt";
		}
		if (value.status() == Status.NULL_VALUE) {
			return "Niet beschikbaar — NULL";
		}
		if (value.status() == Status.INVALID || value.number() == null) {
			return "Onbruikbare bronwaarde";
		}
		var number = value.number();
		if (key.equals("pwc")) {
			return precipitation(number);
		}
		if (key.equals("dd") && (number.signum() <= 0 || number.compareTo(BigDecimal.valueOf(360)) > 0
				|| value.status() == Status.UNKNOWN_CODE)) {
			return "Richting " + number + "° — betekenis onbevestigd";
		}
		int places = switch (key) {
			case "dd", "vv", "dr" -> 0;
			default -> 2;
		};
		String formatted = Math.abs((long) number.scale()) > 1000 ? number.toString()
				: number.setScale(places, RoundingMode.HALF_EVEN).toPlainString();
		return formatted + " " + unit + (key.equals("ff") && number.signum() == 0 ? " gerapporteerd" : "");
	}

	private String precipitation(BigDecimal value) {
		String label;
		try {
			label = switch (value.intValueExact()) {
				case 0 -> "Geen neerslag";
				case 40 -> "Neerslag — soort niet nader gespecificeerd";
				case 50 -> "Motregen";
				case 55 -> "Onderkoelde motregen";
				case 57 -> "Regen en motregen";
				case 60 -> "Regen";
				case 65 -> "Onderkoelde regen";
				case 67 -> "(Mot)regen en sneeuw";
				case 70 -> "Sneeuw";
				case 75 -> "IJsregen";
				case 77 -> "Motsneeuw";
				case 78 -> "IJskristallen";
				case 87 -> "Korrelsneeuw/-hagel";
				case 89 -> "Hagel";
				default -> "Onbekend neerslagtype";
			};
		} catch (ArithmeticException ex) {
			label = "Onbekend neerslagtype";
		}
		return label + " (code " + value + ")";
	}
}
