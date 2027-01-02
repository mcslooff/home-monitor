package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.util.List;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.ui.Model;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nl.tufa.poc.bme680.dashboard.application.ReadLiveMeasurements;
import nl.tufa.poc.bme680.dashboard.application.ReadWeather;
import nl.tufa.poc.bme680.dashboard.application.SensorDirectory;
import nl.tufa.poc.bme680.security.BrowserResponses;
import nl.tufa.poc.bme680.measurement.application.MeasurementReadException;
import nl.tufa.poc.bme680.measurement.application.MeasurementSourceNotFoundException;
import nl.tufa.poc.bme680.remeha.application.ReadRemeha;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure;

@Controller
@RequestMapping("/dashboard")
@RequiredArgsConstructor
@Slf4j
public class DashboardUiController {
	private final ReadLiveMeasurements measurements;
	private final ReadWeather weather;
	private final ReadRemeha remeha;
	private final SensorDirectory sensorDirectory;

	@GetMapping({"", "/"})
	public String home(@RequestParam(required = false) String after, Model model, HttpServletRequest request) {
		try {
			var page = measurements.sources(after);
			populate(page, model);
			model.addAttribute("sensorTiles", page.readings().stream().map(LiveReadingView::from).map(DashboardTileView::sensor).toList());
		} catch (MeasurementReadException failure) {
			log.warn("Dashboard overview: sensor storage read unavailable");
			model.addAttribute("readings", List.of());
			model.addAttribute("sensorTiles", List.of());
			model.addAttribute("sensorWarning", "Sensorwaarden konden niet worden gelezen. Er is geen nieuwe meting bevestigd.");
		}
		if (after == null) {
			model.addAttribute("weatherTiles", DashboardTileView.weather(weather.current()));
			try {
				model.addAttribute("remehaTiles", DashboardTileView.remeha(remeha.current()));
			} catch (RemehaSnapshotFailure | RemehaCollectionFailure | RemehaAuthFailure failure) {
				log.warn("Dashboard overview: Remeha storage read unavailable");
				model.addAttribute("remehaTiles", new DashboardTileView.Remeha(List.of(),
						"Remeha-gegevens konden niet worden gelezen. Andere bronnen blijven beschikbaar.", null));
			}
		}
		model.addAttribute("weather", null);
		model.addAttribute("after", after);
		model.addAttribute("deviceId", null);
		model.addAttribute("refreshPath", request.getContextPath() + "/dashboard" + (after == null ? "" : "?after=" + after));
		return view(request);
	}

	@GetMapping("/sources/{deviceId}")
	public String source(@PathVariable String deviceId, Model model, HttpServletRequest request) {
		try {
			populate(measurements.source(deviceId), model);
		} catch (MeasurementSourceNotFoundException missing) {
			// A registered device may not have sent its first measurement yet.
			Object directory = request.getAttribute("navigationSensors");
			List<?> sensors = directory instanceof List<?> entries ? entries : registeredSensors();
			if (sensors.stream().noneMatch(sensor ->
					sensor instanceof SensorDirectory.Sensor entry && entry.deviceId().equals(deviceId))) {
				throw missing;
			}
			model.addAttribute("readings", List.of());
			model.addAttribute("nextAfter", null);
			model.addAttribute("calculatedAt", java.time.Instant.now().toString());
		}
		model.addAttribute("weather", null);
		model.addAttribute("deviceId", deviceId);
		model.addAttribute("refreshPath", request.getContextPath() + "/dashboard/sources/" + deviceId);
		return view(request);
	}

	private List<SensorDirectory.Sensor> registeredSensors() {
		try {
			return sensorDirectory.sensors();
		} catch (RuntimeException failure) {
			log.warn("Dashboard source: sensor directory unavailable", failure);
			throw new MeasurementReadException(MeasurementReadException.Reason.STORAGE, failure);
		}
	}

	private void populate(ReadLiveMeasurements.Page page, Model model) {
		model.addAttribute("readings", page.readings().stream().map(LiveReadingView::from).toList());
		model.addAttribute("nextAfter", page.nextAfter());
		model.addAttribute("calculatedAt", page.calculatedAt().toString());
		model.addAttribute("calculatedLabel", LiveReadingView.time(page.calculatedAt()));
	}

	private String view(HttpServletRequest request) {
		return BrowserResponses.isFragment(request) ? "dashboard/home :: content" : "dashboard/home";
	}
}
