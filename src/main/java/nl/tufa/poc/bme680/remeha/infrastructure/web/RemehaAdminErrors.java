package nl.tufa.poc.bme680.remeha.infrastructure.web;

import java.io.IOException;

import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nl.tufa.poc.bme680.security.BrowserResponses;

/** Never render or log exception details, request parameters or rejected credential values. */
@ControllerAdvice(assignableTypes = RemehaAdminController.class)
@RequiredArgsConstructor
@Slf4j
public class RemehaAdminErrors {
	private final BrowserResponses responses;

	@ExceptionHandler(ServletRequestBindingException.class)
	public void invalid(HttpServletRequest request, HttpServletResponse response) {
		log.warn("Remeha admin event=rejected reason=INPUT detail=REQUEST_BINDING");
		RemehaAdminController.redirect(request, response, "INPUT");
	}

	@ExceptionHandler(Exception.class)
	public void unavailable(HttpServletRequest request, HttpServletResponse response) throws IOException {
		if ("POST".equals(request.getMethod())) {
			log.error("Remeha admin event=failed reason=STORAGE detail=UNEXPECTED_POST_FAILURE");
			RemehaAdminController.redirect(request, response, "STORAGE");
		} else {
			log.error("Remeha admin event=failed reason=STORAGE detail=STATUS_UNAVAILABLE");
			responses.error(request, response, 503, "De Remeha-instellingen zijn tijdelijk niet leesbaar. "
					+ "Probeer geen acties automatisch opnieuw.");
		}
	}
}
