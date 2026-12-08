package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.io.IOException;

import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.application.MqttBrokerUnavailableException;
import nl.tufa.poc.bme680.identity.application.MqttManagementException;
import nl.tufa.poc.bme680.security.BrowserResponses;

@ControllerAdvice(assignableTypes = MqttUiController.class)
@RequiredArgsConstructor
public class MqttUiErrors {
	private final BrowserResponses responses;

	@ExceptionHandler(MqttManagementException.class)
	public void policy(MqttManagementException failure, HttpServletRequest request, HttpServletResponse response)
			throws IOException {
		int status = switch (failure.reason()) {
			case INVALID_REQUEST -> 400;
			case NOT_FOUND -> 404;
			case CONFLICT -> 409;
		};
		responses.error(request, response, status, failure.getMessage() + " Open het overzicht en controleer de actuele toestand.");
	}

	@ExceptionHandler({ServletRequestBindingException.class, MethodArgumentTypeMismatchException.class})
	public void invalid(HttpServletRequest request, HttpServletResponse response) throws IOException {
		responses.error(request, response, 400, "Ongeldig formulier. Open het overzicht en begin opnieuw.");
	}

	@ExceptionHandler({DataAccessException.class, TransactionException.class, MqttBrokerUnavailableException.class})
	public void unavailable(HttpServletRequest request, HttpServletResponse response) throws IOException {
		responses.error(request, response, 503, "Toestand te onderzoeken: de wijziging kan al gecommit zijn; "
				+ "de broker kan gestopt blijven. Niet automatisch opnieuw proberen. Controleer de actuele accounts en "
				+ "herstel de broker volgens het runbook. Een verloren secret vereist daarna een bewuste nieuwe rotatie. "
				+ "Het overzicht bewijst alleen databasegegevens, niet dat de broker beschikbaar is.");
	}

	@ExceptionHandler(Exception.class)
	public void unexpected(HttpServletRequest request, HttpServletResponse response) throws IOException {
		unavailable(request, response);
	}
}
