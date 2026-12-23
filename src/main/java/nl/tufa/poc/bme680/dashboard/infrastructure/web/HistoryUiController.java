package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.view.RedirectView;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.dashboard.application.ReadHistoricalMeasurements;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketPeriod;
import nl.tufa.poc.bme680.security.BrowserResponses;

@Controller
@RequiredArgsConstructor
public class HistoryUiController {
	private final ReadHistoricalMeasurements measurements;

	@GetMapping({"/dashboard/sources/{deviceId}/history", "/dashboard/sources/{deviceId}/periods"})
	public Object history(@PathVariable String deviceId, @RequestParam MultiValueMap<String, String> parameters,
			Model model, HttpServletRequest request, HttpServletResponse response) {
		boolean periods = BrowserResponses.path(request).endsWith("/periods");
		if (parameters.values().stream().anyMatch(values -> values.size() != 1)) {
			throw new IllegalArgumentException("Duplicate filter");
		}
		Map<String, String> filters = parameters.entrySet().stream()
				.collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().getFirst()));
		var dataFilters = new java.util.HashMap<>(filters);
		dataFilters.remove("preset");
		var page = measurements.load(deviceId, dataFilters, periods);
		String requestedPreset = filters.containsKey("from") ? filters.get("preset") : filters.getOrDefault("range", "24h");
		String preset = HistoryWindowChoice.selected(requestedPreset, page.selection().window().from(),
				page.selection().window().to(), false);
		var history = HistoryView.from(page, request.getContextPath() + "/dashboard/sources/" + deviceId, preset);
		if (!filters.containsKey("from") && !BrowserResponses.isFragment(request)) {
			var redirect = new RedirectView(history.links().canonical(), false);
			redirect.setExposeModelAttributes(false);
			return redirect;
		}
		response.setHeader("HX-Push-Url", history.links().canonical());
		model.addAttribute("history", history);
		model.addAttribute("periodMode", periods);
		model.addAttribute("metrics", HistoryMetric.ALL);
		model.addAttribute("periodOptions", periodOptions());
		return BrowserResponses.isFragment(request) ? "dashboard/history :: content" : "dashboard/history";
	}

	static java.util.List<PeriodOption> periodOptions() {
		return java.util.List.of(MeasurementBucketPeriod.MINUTE, MeasurementBucketPeriod.HOUR,
				MeasurementBucketPeriod.DAY, MeasurementBucketPeriod.WEEK, MeasurementBucketPeriod.MONTH,
				MeasurementBucketPeriod.QUARTER, MeasurementBucketPeriod.YEAR).stream()
				.map(period -> new PeriodOption(period.name().toLowerCase(java.util.Locale.ROOT), HistoryView.resolution(period), period))
				.toList();
	}

	public record PeriodOption(String key, String label, MeasurementBucketPeriod value) { }
}
