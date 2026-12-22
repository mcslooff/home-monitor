package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.io.IOException;
import java.time.DateTimeException;

import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.ModelAndView;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.security.BrowserResponses;
import nl.tufa.poc.bme680.weather.domain.port.WeatherPersistenceFailure;
import nl.tufa.poc.bme680.dashboard.application.HistoryFilterException;

@ControllerAdvice(assignableTypes = WeatherUiController.class)
@RequiredArgsConstructor
public class WeatherUiErrors {
	private final BrowserResponses responses;

	@ExceptionHandler(HistoryFilterException.class)
	public ModelAndView filters(HistoryFilterException failure, HttpServletRequest request, HttpServletResponse response) {
		return HistoryFilterRecovery.view(failure, request, response);
	}

	@ExceptionHandler({IllegalArgumentException.class, DateTimeException.class, ServletRequestBindingException.class})
	public void invalid(HttpServletRequest request, HttpServletResponse response) throws IOException {
		responses.error(request, response, 400, "Kies één KNMI-meetwaarde en een venster van maximaal vier dagen. "
				+ "Gebruik hele seconden in ISO-8601 met UTC-offset en beide grenzen, of één vooringesteld venster. "
				+ "Bij te veel meetpunten: kies een korter venster. Er wordt niets stilzwijgend afgekapt.");
	}

	@ExceptionHandler(WeatherPersistenceFailure.class)
	public void unavailable(HttpServletRequest request, HttpServletResponse response) throws IOException {
		responses.error(request, response, 503, "KNMI-historie is tijdelijk niet beschikbaar. Probeer het later opnieuw.");
	}
}
