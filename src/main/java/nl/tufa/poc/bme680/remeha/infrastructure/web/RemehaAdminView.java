package nl.tufa.poc.bme680.remeha.infrastructure.web;

import java.time.Instant;
import java.util.Set;

import nl.tufa.poc.bme680.remeha.application.RemehaAuthentication;

/** Presentation only: does not read secrets or grant permission to perform an operation. */
public record RemehaAdminView(String title, String explanation, boolean credentialsPrimary,
		boolean credentialsOpen, boolean settingsOpen, boolean canValidate, boolean canEnable,
		boolean disablePrimary, boolean waiting, boolean keyHelp) {

	public static RemehaAdminView of(RemehaAuthentication.Status status, Instant now, String result) {
		boolean waiting = status.nextAttemptAt().isAfter(now);
		boolean busy = status.operationInProgress();
		String title;
		String explanation;
		if (busy) {
			title = "Aanmelden of vernieuwen bezig";
			explanation = "Aanmelden of tokenvernieuwing bezig. Wacht en vernieuw de status. "
					+ "Je kunt hieronder uitschakelen om de lopende verwerking ongeldig te maken.";
		} else if (status.authenticationBlocked()) {
			title = "Opnieuw aanmelden nodig";
			explanation = "De koppeling is gepauzeerd. Meld het account bewust opnieuw aan. "
					+ "Uit- en inschakelen of een herstart heft deze blokkade niet op.";
		} else if (!status.configured()) {
			title = "Nog niet gekoppeld";
			explanation = "Koppel eerst je Remeha Home-account. Daarna kies je afzonderlijk of Home Monitor gegevens mag ophalen.";
		} else if (!status.enabled()) {
			title = "Klaar voor uitlezen";
			explanation = "Het account is gekoppeld. Geef hieronder afzonderlijk toestemming om gegevens op te halen.";
		} else {
			title = "Uitlezen ingeschakeld";
			explanation = "Toestemming is ingeschakeld. Dit zegt niet of het apparaat online is of de gegevens actueel zijn.";
		}
		boolean validationFeedback = Set.of("INPUT", "BUSY", "AUTHENTICATION", "KEY", "TRANSPORT", "REMOTE", "RESPONSE", "STORAGE")
				.contains(result);
		return new RemehaAdminView(title, explanation, !status.configured(),
				!busy && (status.authenticationBlocked() || validationFeedback),
				"settings".equals(result) || "INPUT".equals(result),
				!busy && !waiting, status.configured() && !status.enabled() && !status.authenticationBlocked() && !busy,
				status.enabled() || busy, waiting, "KEY".equals(result));
	}
}
