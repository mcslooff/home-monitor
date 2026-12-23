package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.io.IOException;

import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.ModelAndView;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.measurement.application.MeasurementReadException;
import nl.tufa.poc.bme680.measurement.application.MeasurementSourceNotFoundException;
import nl.tufa.poc.bme680.measurement.application.MeasurementAggregationLimitException;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketLimitException;
import nl.tufa.poc.bme680.security.BrowserResponses;
import nl.tufa.poc.bme680.dashboard.application.HistoryFilterException;

@ControllerAdvice(assignableTypes = {DashboardUiController.class, HistoryUiController.class})
@RequiredArgsConstructor
public class DashboardUiErrors {
	private final BrowserResponses responses;

	@ExceptionHandler(HistoryFilterException.class)
	public ModelAndView filters(HistoryFilterException failure, HttpServletRequest request, HttpServletResponse response) {
		return HistoryFilterRecovery.view(failure, request, response);
	}

	@ExceptionHandler({IllegalArgumentException.class, ServletRequestBindingException.class})
	public void invalid(HttpServletRequest request, HttpServletResponse response) throws IOException {
		responses.error(request, response, 400, "De bron, meetwaarde of tijdgrenzen zijn ongeldig. "
				+ "Gebruik ISO-tijden met offset, hoogstens 366 dagen en één rapportage venster. "
				+ "Open het bronoverzicht opnieuw om filters te herstellen.");
	}

	@ExceptionHandler({MeasurementAggregationLimitException.class, MeasurementBucketLimitException.class})
	public void limit(HttpServletRequest request, HttpServletResponse response) throws IOException {
		responses.error(request, response, 400, "Kies een korter rapportage venster: maximaal 50.000 metingen "
				+ "en 600 grafiekpunten of periodes. Het aggregatie niveau blijft ongewijzigd.");
	}

	@ExceptionHandler(MeasurementSourceNotFoundException.class)
	public void missing(HttpServletRequest request, HttpServletResponse response) throws IOException {
		responses.error(request, response, 404, "Voor deze bron zijn geen meetgegevens gevonden.");
	}

	@ExceptionHandler(MeasurementReadException.class)
	public void unavailable(HttpServletRequest request, HttpServletResponse response) throws IOException {
		responses.error(request, response, 503, "Meetgegevens zijn tijdelijk niet beschikbaar. "
				+ "Er is geen geslaagde verversing. Probeer het later opnieuw.");
	}
}
