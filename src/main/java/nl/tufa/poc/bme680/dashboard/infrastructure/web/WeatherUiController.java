package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.util.Arrays;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.view.RedirectView;
import org.springframework.web.util.UriComponentsBuilder;

import jakarta.servlet.http.HttpServletRequest;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.dashboard.application.ReadWeather;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;

@Controller
@RequestMapping("/dashboard/weather")
@RequiredArgsConstructor
public class WeatherUiController {
	private final ReadWeather weather;

	@GetMapping({"", "/"})
	public String current(Model model) {
		model.addAttribute("weather", WeatherView.from(weather.current()));
		return "dashboard/weather";
	}

	@GetMapping("/history")
	public Object history(@RequestParam(required = false) String metric, @RequestParam(required = false) String from,
			@RequestParam(required = false) String to, @RequestParam(required = false) String range, Model model,
			HttpServletRequest request, @RequestParam(required = false) String preset) {
		var history = WeatherHistoryView.from(weather.history(metric, from, to, range));
		String selected = HistoryWindowChoice.selected(from == null ? (range == null ? "24h" : range) : preset,
				java.time.Instant.parse(history.from()), java.time.Instant.parse(history.to()), true);
		var builder = UriComponentsBuilder.fromPath(request.getContextPath() + "/dashboard/weather/history")
				.queryParam("metric", history.field().key()).queryParam("from", history.from()).queryParam("to", history.to());
		if (!"custom".equals(selected)) {
			builder.queryParam("preset", selected);
		}
		String canonical = builder.build().encode().toUriString();
		if (from == null) {
			var redirect = new RedirectView(canonical, false);
			redirect.setExposeModelAttributes(false);
			return redirect;
		}
		model.addAttribute("history", history);
		model.addAttribute("canonical", canonical);
		model.addAttribute("windowPreset", selected);
		model.addAttribute("metrics", Arrays.stream(WeatherParameter.values()).map(WeatherField::of).toList());
		return "dashboard/weather-history";
	}
}
