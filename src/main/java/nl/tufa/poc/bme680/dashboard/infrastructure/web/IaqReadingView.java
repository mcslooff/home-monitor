package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import nl.tufa.poc.bme680.measurement.domain.model.IndicativeIaq;

/** Formatting and decorative color only; the model has already selected and rounded the index. */
public record IaqReadingView(String value, boolean available, String indicatorClass, String reason,
		String resistance, String baseline, String ratio, String from, String to, int hours,
		String referenceReadAt, String model) {
	public static IaqReadingView from(IndicativeIaq.Value score, Instant measuredAt) {
		var reference = score.reference();
		Instant end = measuredAt.truncatedTo(ChronoUnit.HOURS);
		return new IaqReadingView(score.available() ? score.index().toString() : "—", score.available(),
				color(score.index()), switch (score.status()) {
					case AVAILABLE -> "Relatieve index · lager = lager indicatief niveau";
					case FUTURE_MEASUREMENT -> "Meettijd in de toekomst; controleer de bronklok";
					case MISSING_COMPENSATION -> "Gecompenseerde gasweerstand ontbreekt";
					case UNSUPPORTED_VERSION -> "Compensatieversie niet ondersteund";
					case INVALID_RESISTANCE -> "Geen positieve gecompenseerde gasweerstand";
					case INSUFFICIENT_REFERENCE -> "Onvoldoende referentiegegevens";
					case REFERENCE_UNAVAILABLE -> "Referentie kon niet worden gelezen";
				}, decimal(score.resistance()), decimal(reference == null ? null : reference.baseline()), decimal(score.ratio()),
				end.minus(7, ChronoUnit.DAYS).toString(), end.toString(),
				reference == null ? 0 : reference.filledHours(),
				reference == null ? "—" : reference.loadedAt().toString(),
				"relative-iaq-v" + IndicativeIaq.MODEL_VERSION + " · compensatie v" + IndicativeIaq.COMPENSATION_VERSION);
	}

	static String color(Integer index) {
		if (index == null) return "iaq-missing";
		if (index <= 50) return "iaq-band-0";
		if (index <= 100) return "iaq-band-1";
		if (index <= 150) return "iaq-band-2";
		if (index <= 200) return "iaq-band-3";
		if (index <= 250) return "iaq-band-4";
		if (index <= 350) return "iaq-band-5";
		return "iaq-band-6";
	}

	private static String decimal(BigDecimal value) {
		return value == null ? "—" : value.stripTrailingZeros().toPlainString();
	}
}
