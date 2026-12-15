package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.util.Arrays;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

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
	public String history(@RequestParam(required = false) String metric, @RequestParam(required = false) String from,
			@RequestParam(required = false) String to, @RequestParam(required = false) String range, Model model) {
		model.addAttribute("history", WeatherHistoryView.from(weather.history(metric, from, to, range)));
		model.addAttribute("metrics", Arrays.stream(WeatherParameter.values()).map(WeatherField::of).toList());
		model.addAttribute("range", range == null ? "24h" : range);
		return "dashboard/weather-history";
	}
}
