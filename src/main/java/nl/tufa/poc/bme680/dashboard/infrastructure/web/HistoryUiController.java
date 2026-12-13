package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.dashboard.application.ReadHistoricalMeasurements;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketPeriod;
import nl.tufa.poc.bme680.security.BrowserResponses;

@Controller
@RequiredArgsConstructor
public class HistoryUiController {
	private final ReadHistoricalMeasurements measurements;

	@GetMapping({"/dashboard/sources/{deviceId}/history", "/dashboard/sources/{deviceId}/periods"})
	public String history(@PathVariable String deviceId, @RequestParam MultiValueMap<String, String> parameters,
			Model model, HttpServletRequest request) {
		boolean periods = BrowserResponses.path(request).endsWith("/periods");
		if (parameters.values().stream().anyMatch(values -> values.size() != 1)) {
			throw new IllegalArgumentException("Duplicate filter");
		}
		Map<String, String> filters = parameters.entrySet().stream()
				.collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().getFirst()));
		var page = measurements.load(deviceId, filters, periods);
		model.addAttribute("history", HistoryView.from(page, request.getContextPath() + "/dashboard/sources/" + deviceId));
		model.addAttribute("periodMode", periods);
		model.addAttribute("metrics", HistoryMetric.ALL);
		model.addAttribute("periodOptions", java.util.List.of(MeasurementBucketPeriod.MINUTE, MeasurementBucketPeriod.HOUR,
				MeasurementBucketPeriod.DAY, MeasurementBucketPeriod.WEEK, MeasurementBucketPeriod.MONTH,
				MeasurementBucketPeriod.QUARTER, MeasurementBucketPeriod.YEAR).stream()
				.map(period -> new PeriodOption(period.name().toLowerCase(java.util.Locale.ROOT), HistoryView.resolution(period), period))
				.toList());
		return BrowserResponses.isFragment(request) ? "dashboard/history :: content" : "dashboard/history";
	}

	public record PeriodOption(String key, String label, MeasurementBucketPeriod value) { }
}
