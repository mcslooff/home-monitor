package nl.tufa.poc.bme680.remeha.infrastructure.web;

import java.util.List;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.remeha.application.ReadRemeha;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingKey;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingMetric;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotPage;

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

	@GetMapping("/history")
	public String historyChoice(Model model) {
		model.addAttribute("remehaView", RemehaReadingView.current(readings.current()));
		return "dashboard/remeha-history-choice";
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
	public String history(@PathVariable String key, Model model, HttpServletRequest request, HttpServletResponse response) {
		RemehaReadingKey.identity(key);
		var current = readings.current();
		var filters = RemehaReadingFilters.parse(request.getParameterMap(), current.renderedAt(), false);
		var history = filters.valid()
				? readings.history(current, key, filters.metric(), filters.zone(),
						filters.start().toString(), filters.end().toString(), null, filters.cursor())
				: new ReadRemeha.History(current, key, RemehaReadingMetric.valueOf(filters.metric()), filters.zone(),
						current.renderedAt(), current.renderedAt(), new RemehaSnapshotPage(List.of(), null), null);
		if (!filters.valid()) response.setStatus(400);
		model.addAttribute("filters", filters);
		model.addAttribute("history", RemehaReadingView.history(history));
		model.addAttribute("remehaView", RemehaReadingView.current(history.current()));
		model.addAttribute("context", RemehaReadingView.historyContext(current, key, filters.metric(), filters.zone()));
		return "dashboard/remeha-history";
	}

	@GetMapping("/{key}/energy")
	public String energy(@PathVariable String key, Model model, HttpServletRequest request, HttpServletResponse response) {
		RemehaReadingKey.identity(key);
		var current = readings.current();
		var filters = RemehaReadingFilters.parse(request.getParameterMap(), current.renderedAt(), true);
		var energy = filters.valid()
				? readings.energy(current, key, filters.granularity(), filters.start().toString(), filters.end().toString(), filters.cursor())
				: new ReadRemeha.Energy(current, key, Granularity.valueOf(filters.granularity()),
						current.renderedAt(), current.renderedAt(), List.of(), null, null);
		if (!filters.valid()) response.setStatus(400);
		model.addAttribute("filters", filters);
		model.addAttribute("energy", RemehaReadingView.energy(energy, RemehaEnergySeries.valueOf(filters.series())));
		model.addAttribute("remehaView", RemehaReadingView.current(energy.current()));
		return "dashboard/remeha-energy";
	}
}
