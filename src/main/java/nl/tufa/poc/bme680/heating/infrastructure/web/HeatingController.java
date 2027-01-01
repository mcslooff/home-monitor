package nl.tufa.poc.bme680.heating.infrastructure.web;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.heating.application.ReadHeatingAnalysis;

@Controller
@RequiredArgsConstructor
public class HeatingController {
	private final ReadHeatingAnalysis analysis;
	private final Clock clock;

	@GetMapping("/dashboard/heating")
	public String read(Model model, HttpServletRequest request, HttpServletResponse response) {
		var filters = HeatingFilters.parse(request.getParameterMap(), clock.instant());
		model.addAttribute("filters", filters);
		if (!filters.valid()) {
			model.addAttribute("options", analysis.options(filters.source()));
			response.setStatus(400);
			return "dashboard/heating";
		}
		if (filters.preset()) {
			// Resolve relative presets once: copied URLs must describe a fixed selection after login.
			return "redirect:/dashboard/heating?from=" + encode(filters.window().from().toString())
					+ "&to=" + encode(filters.window().to().toString()) + "&source=" + encode(analysis.source(filters.source()))
					+ "&selection=" + encode(filters.selection()) + "&sensor=" + encode(filters.sensor());
		}
		var report = analysis.read(filters.window(), filters.source(), filters.selection(), filters.sensor());
		model.addAttribute("analysis", HeatingView.from(report));
		model.addAttribute("options", new ReadHeatingAnalysis.Options(report.source(), report.choices(), report.sensors(), report.sensorCatalogStatus()));
		return "dashboard/heating";
	}

	private String encode(String value) { return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8); }
}
