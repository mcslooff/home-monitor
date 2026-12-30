package nl.tufa.poc.bme680.remeha.infrastructure.web;

import java.util.Arrays;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.remeha.application.ReadRemeha;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingMetric;

@Controller
@RequestMapping("/dashboard/remeha")
@RequiredArgsConstructor
public class RemehaReadController {
	private final ReadRemeha readings;

	@GetMapping({"", "/"})
	public String current(Model model) {
		model.addAttribute("remehaView", RemehaReadingView.current(readings.current()));
		return "dashboard/remeha";
	}

	@GetMapping("/{key}")
	public String detail(@PathVariable String key, Model model) {
		var current = readings.current();
		var appliance = readings.appliance(current, key).orElseThrow(ReadRemeha.NotFound::new);
		model.addAttribute("remehaView", RemehaReadingView.current(current));
		model.addAttribute("device", RemehaReadingView.device(appliance, current.renderedAt()));
		return "dashboard/remeha-detail";
	}

	@GetMapping("/{key}/history")
	public String history(@PathVariable String key, @RequestParam(required = false) String metric,
			@RequestParam(required = false) String zone, @RequestParam(required = false) String from,
			@RequestParam(required = false) String to, @RequestParam(required = false) String range,
			@RequestParam(required = false) String before, Model model, HttpServletRequest request) {
		unique(request);
		var history = readings.history(key, metric, zone, from, to, range, before);
		model.addAttribute("history", RemehaReadingView.history(history));
		model.addAttribute("remehaView", RemehaReadingView.current(history.current()));
		model.addAttribute("metrics", Arrays.stream(RemehaReadingMetric.values())
				.filter(m -> m.scope() == history.metric().scope()).toList());
		return "dashboard/remeha-history";
	}

	@GetMapping("/{key}/energy")
	public String energy(@PathVariable String key, @RequestParam(required = false) String granularity,
			@RequestParam(required = false) String from, @RequestParam(required = false) String to,
			@RequestParam(required = false) String after, Model model, HttpServletRequest request) {
		unique(request);
		var energy = readings.energy(key, granularity, from, to, after);
		model.addAttribute("energy", RemehaReadingView.energy(energy));
		model.addAttribute("remehaView", RemehaReadingView.current(energy.current()));
		return "dashboard/remeha-energy";
	}

	private void unique(HttpServletRequest request) {
		if (request.getParameterMap().values().stream().anyMatch(values -> values.length != 1)) {
			throw new IllegalArgumentException("Choose each Remeha filter once");
		}
	}
}
