package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Reuses the shared sensor directory; no measurement history is loaded for the choice. */
@Controller
public class SensorHistoryChoiceController {
	@GetMapping("/dashboard/sensors/history")
	public String historyChoice() {
		return "dashboard/sensor-history-choice";
	}
}
