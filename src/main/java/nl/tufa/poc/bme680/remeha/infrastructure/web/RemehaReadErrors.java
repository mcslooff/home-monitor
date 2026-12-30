package nl.tufa.poc.bme680.remeha.infrastructure.web;

import java.io.IOException;
import java.time.DateTimeException;

import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.remeha.application.ReadRemeha;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure;
import nl.tufa.poc.bme680.security.BrowserResponses;

@ControllerAdvice(assignableTypes = RemehaReadController.class)
@RequiredArgsConstructor
public class RemehaReadErrors {
	private final BrowserResponses responses;

	@ExceptionHandler(ReadRemeha.NotFound.class)
	public void missing(HttpServletRequest request, HttpServletResponse response) throws IOException {
		responses.error(request, response, 404, "Dit apparaat staat niet in de laatste Remeha-collectie. "
				+ "Een bewaarde historielink kan nog wel opgeslagen gegevens tonen.");
	}

	@ExceptionHandler({IllegalArgumentException.class, DateTimeException.class, ServletRequestBindingException.class})
	public void invalid(HttpServletRequest request, HttpServletResponse response) throws IOException {
		responses.error(request, response, 400, "Kies een geldige Remeha-meetwaarde, selectie en ISO-8601-tijden met UTC-offset. "
				+ "Historie: maximaal 31 dagen en 20 collecties per pagina. Energie: DAILY maximaal 7 dagen, "
				+ "MONTHLY 370 dagen of YEARLY 1100 dagen, maximaal 64 perioden per pagina. Gebruik de vervolglinks.");
	}

	@ExceptionHandler({RemehaSnapshotFailure.class, RemehaCollectionFailure.class, RemehaAuthFailure.class})
	public void unavailable(HttpServletRequest request, HttpServletResponse response) throws IOException {
		responses.error(request, response, 503, "De opgeslagen Remeha-gegevens zijn tijdelijk niet leesbaar. "
				+ "Er wordt geen providerrequest gestart en oude gegevens krijgen geen nieuwe versheidsclaim.");
	}
}
