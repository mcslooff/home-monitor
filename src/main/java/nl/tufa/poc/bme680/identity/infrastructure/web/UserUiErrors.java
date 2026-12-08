package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.io.IOException;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.application.UserManagementException;
import nl.tufa.poc.bme680.security.BrowserResponses;

@ControllerAdvice(assignableTypes = UserUiController.class)
@RequiredArgsConstructor
public class UserUiErrors {
	private final BrowserResponses responses;

	@ExceptionHandler(UserManagementException.class)
	public void policy(UserManagementException failure, HttpServletRequest request, HttpServletResponse response)
			throws IOException {
		int status = switch (failure.reason()) {
			case INVALID_REQUEST -> 400;
			case NOT_FOUND -> 404;
			case CONFLICT -> 409;
		};
		String message = switch (failure.getMessage()) {
			case "Cannot remove your own administrator role" -> "Je kunt je eigen beheerdersrol niet verwijderen. Vraag een andere beheerder.";
			case "Cannot lock your own account" -> "Je kunt je eigen account niet vergrendelen. Vraag een andere beheerder.";
			case "Cannot delete your own account" -> "Je kunt je eigen account niet verwijderen. Vraag een andere beheerder.";
			case "Cannot delete, lock or demote the last enabled administrator" -> "Er moet minstens één ingeschakelde beheerder overblijven. Een vergrendelde beheerder telt niet mee.";
			case "Username already exists or is reserved" -> "Deze gebruikersnaam bestaat al of is permanent gereserveerd.";
			default -> switch (failure.reason()) {
				case INVALID_REQUEST -> "De accountgegevens zijn ongeldig.";
				case NOT_FOUND -> "Dit HTTP-account bestaat niet meer.";
				case CONFLICT -> "De wijziging is in conflict met de actuele accountgegevens.";
			};
		};
		responses.error(request, response, status, message + " Open het overzicht om de actuele toestand te bekijken.");
	}

	@ExceptionHandler(AdminFormNonces.ExpiredFormException.class)
	public void expired(HttpServletRequest request, HttpServletResponse response) throws IOException {
		responses.error(request, response, 409, "Dit formulier is verlopen of al gebruikt. Open de accountpagina opnieuw; herhaal de actie niet automatisch.");
	}

	@ExceptionHandler({ServletRequestBindingException.class, MethodArgumentTypeMismatchException.class})
	public void invalid(HttpServletRequest request, HttpServletResponse response) throws IOException {
		responses.error(request, response, 400, "Het formulier is ongeldig. Open de accountpagina opnieuw. Wachtwoorden worden niet bewaard.");
	}

	@ExceptionHandler(DataIntegrityViolationException.class)
	public void conflict(HttpServletRequest request, HttpServletResponse response) throws IOException {
		responses.error(request, response, 409, "De wijziging is in conflict met bestaande accountgegevens. Controleer het overzicht.");
	}

	@ExceptionHandler({DataAccessException.class, TransactionException.class, Exception.class})
	public void unavailable(HttpServletRequest request, HttpServletResponse response) throws IOException {
		responses.error(request, response, 503, "De uitkomst is niet zeker: de accountwijziging kan al opgeslagen zijn. "
				+ "Probeer niet automatisch opnieuw. Controleer de actuele accounts nadat de opslag beschikbaar is. "
				+ "Wachtwoorden worden niet bewaard of opnieuw getoond.");
	}
}
