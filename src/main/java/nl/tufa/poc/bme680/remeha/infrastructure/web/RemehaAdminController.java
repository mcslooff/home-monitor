package nl.tufa.poc.bme680.remeha.infrastructure.web;

import java.time.Instant;
import java.time.Clock;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nl.tufa.poc.bme680.identity.infrastructure.web.AdminFormNonces;
import nl.tufa.poc.bme680.remeha.application.RemehaAuthentication;
import nl.tufa.poc.bme680.remeha.application.RemehaCollector;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaCollectionSettings;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionSettingsStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore.Outcome;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure.Reason;
import nl.tufa.poc.bme680.security.BrowserResponses;

/** Only the bounded account-name hint may enter the session/model; never passwords, tokens or provider responses. */
@Controller
@RequestMapping("/admin/ui/remeha")
@RequiredArgsConstructor
@Slf4j
public class RemehaAdminController {
	private static final String ACCOUNT_HINT = RemehaAdminController.class.getName() + ".account";
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss XXX")
			.withZone(ZoneId.of("Europe/Amsterdam"));
	private final RemehaAuthentication authentication;
	private final RemehaCollector collector;
	private final AdminFormNonces nonces;
	private final RemehaCollectionSettingsStore settings;
	private final Clock clock;

	@GetMapping
	public String page(@RequestParam(defaultValue = "") String result, Model model,
			HttpServletRequest request, HttpServletResponse response) {
		response.setHeader("Cache-Control", "no-store");
		var status = authentication.status();
		model.addAttribute("remeha", status);
		model.addAttribute("adminView", RemehaAdminView.of(status, clock.instant(), result));
		var collection = collector.status();
		model.addAttribute("collectorAvailable", collector.available());
		model.addAttribute("collectionWarning", switch (collection.outcome()) {
			case AUTHENTICATION, RATE_LIMIT, REMOTE, TRANSPORT, RESPONSE, STORAGE -> true;
			default -> false;
		});
		model.addAttribute("collectionOutcome", collectionMessage(collection.outcome()));
		model.addAttribute("collectionAttemptedAt", time(collection.attemptedAt()));
		model.addAttribute("collectionSucceededAt", time(collection.succeededAt()));
		model.addAttribute("collectionNextAttemptAt", time(collection.nextAttemptAt().isAfter(status.nextAttemptAt())
				? collection.nextAttemptAt() : status.nextAttemptAt()));
		var account = request.getSession().getAttribute(ACCOUNT_HINT);
		model.addAttribute("account", account instanceof String ? account : "");
		model.addAttribute("validatedAt", time(status.validatedAt()));
		model.addAttribute("nextAttemptAt", time(status.nextAttemptAt()));
		model.addAttribute("lastFailure", status.lastFailure() == null ? "Geen" : message(status.lastFailure().name()));
		model.addAttribute("feedback", message(result));
		model.addAttribute("validationNonce", nonces.issue(request.getSession(), binding("validate", status.revision())));
		model.addAttribute("enableNonce", nonces.issue(request.getSession(), binding("enable", status.revision())));
		model.addAttribute("disableNonce", nonces.issue(request.getSession(), binding("disable", status.revision())));
		var policy = settings.current();
		model.addAttribute("collectionSettings", policy);
		model.addAttribute("settingsNonce", nonces.issue(request.getSession(), binding("settings", policy.revision())));
		return "admin/remeha";
	}

	@PostMapping(path = "/settings", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
	public void settings(@RequestParam(defaultValue = "") String nonce, @RequestParam(defaultValue = "") String revision,
			@RequestParam(defaultValue = "") String dashboardMinutes, @RequestParam(defaultValue = "") String dailyMinutes,
			@RequestParam(defaultValue = "") String monthlyMinutes, @RequestParam(defaultValue = "") String yearlyMinutes,
			@RequestParam(defaultValue = "") String processingDelayMinutes, @RequestParam(defaultValue = "") String dailyHistoryDays,
			@RequestParam(defaultValue = "") String monthlyHistoryMonths, HttpServletRequest request, HttpServletResponse response) {
		mutate("settings", nonce, revision, request, response, version -> {
			try {
				settings.save(new RemehaCollectionSettings(version, number(dashboardMinutes), number(dailyMinutes),
						number(monthlyMinutes), number(yearlyMinutes), number(processingDelayMinutes),
						number(dailyHistoryDays), number(monthlyHistoryMonths)));
			} catch (IllegalArgumentException failure) {
				throw new RemehaAuthFailure(Reason.INPUT);
			}
		});
	}

	private int number(String value) {
		if (!value.matches("[0-9]{1,5}")) {
			throw new RemehaAuthFailure(Reason.INPUT);
		}
		return Integer.parseInt(value);
	}

	@PostMapping(path = "/validate", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
	public void validate(@RequestParam(defaultValue = "") String nonce, @RequestParam(defaultValue = "") String revision,
			@RequestParam(defaultValue = "") String account, @RequestParam(defaultValue = "") String password,
			HttpServletRequest request, HttpServletResponse response) {
		mutate("validate", nonce, revision, request, response,
				version -> {
					// Keep only a display hint after nonce validation, including failures before provider login.
					if (account != null && !account.isBlank() && account.length() <= 254
							&& account.codePoints().noneMatch(Character::isISOControl)) {
						request.getSession().setAttribute(ACCOUNT_HINT, account);
					}
					authentication.validateAndSave(version, account, password);
				});
	}

	@PostMapping(path = "/enable", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
	public void enable(@RequestParam(defaultValue = "") String nonce, @RequestParam(defaultValue = "") String revision,
			HttpServletRequest request, HttpServletResponse response) {
		mutate("enable", nonce, revision, request, response, version -> authentication.setEnabled(version, true));
	}

	@PostMapping(path = "/disable", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
	public void disable(@RequestParam(defaultValue = "") String nonce, @RequestParam(defaultValue = "") String revision,
			HttpServletRequest request, HttpServletResponse response) {
		mutate("disable", nonce, revision, request, response, version -> authentication.setEnabled(version, false));
	}

	private void mutate(String action, String nonce, String revision, HttpServletRequest request,
			HttpServletResponse response, java.util.function.LongConsumer operation) {
		String result;
		try {
			if (request.getQueryString() != null || !revision.matches("[0-9]{1,18}")) {
				throw new RemehaAuthFailure(Reason.INPUT);
			}
			long version = Long.parseLong(revision);
			nonces.consume(request.getSession(), nonce, binding(action, version));
			operation.accept(version);
			result = action;
			log.info("Remeha admin action={} event=completed revision={}", action, version);
		} catch (AdminFormNonces.ExpiredFormException failure) {
			result = Reason.STALE.name();
			log.warn("Remeha admin action={} event=rejected reason=STALE", action);
		} catch (RemehaAuthFailure failure) {
			result = failure.reason().name();
			log.warn("Remeha admin action={} event=failed reason={}", action, failure.reason());
		}
		redirect(request, response, result);
	}

	static void redirect(HttpServletRequest request, HttpServletResponse response, String result) {
		response.setHeader("Cache-Control", "no-store");
		String destination = request.getContextPath() + "/admin/ui/remeha?result=" + result;
		if (BrowserResponses.isFragment(request)) {
			response.setHeader("HX-Redirect", destination);
			response.setStatus(200);
		} else {
			response.setHeader("Location", destination);
			response.setStatus(303);
		}
	}

	private String binding(String action, long revision) {
		return "remeha:" + action + ":" + revision;
	}

	private String time(Instant value) {
		return value == null || value.equals(Instant.EPOCH) ? "Niet beschikbaar" : TIME.format(value);
	}

	private String message(String code) {
		return switch (code) {
			case "settings" -> "De ophaalperioden zijn opgeslagen. Toestemming en accountgegevens zijn niet gewijzigd.";
			case "validate" -> "Het account is gekoppeld en veilig opgeslagen. Uitlezen staat uit; schakel dit afzonderlijk in.";
			case "enable" -> "Toestemming voor periodiek uitlezen is ingeschakeld. Bekijk hieronder de actuele stand.";
			case "disable" -> "Uitlezen is uitgeschakeld. Een late validatie- of refreshreactie kan dit niet opnieuw inschakelen.";
			case "INPUT" -> "Controleer de ingevoerde waarden en toegestane grenzen. Open bij een ongeldig formulier de pagina opnieuw.";
			case "BUSY" -> "Er loopt een authenticatiepoging of de wachttijd is nog niet voorbij. Vernieuw de status; probeer niet automatisch opnieuw.";
			case "STALE" -> "Dit formulier is verlopen, al gebruikt of de instellingen zijn gewijzigd. Vernieuw de status en kies je actie opnieuw.";
			case "DISABLED" -> "Valideer eerst credentials voordat je uitlezen inschakelt.";
			case "AUTHENTICATION" -> "Remeha heeft de authenticatie afgewezen of hervalidatie is nodig. Controleer het account en wachtwoord en valideer opnieuw na de wachttijd.";
			case "KEY" -> "De encryptiesleutel ontbreekt, is onbruikbaar of past niet bij de opslag. Controleer de externe keyfile; er is geen plaintextfallback.";
			case "TRANSPORT", "REMOTE" -> "Remeha is tijdelijk niet bereikbaar of beschikbaar. Wacht tot de aangegeven tijd en probeer alleen bewust opnieuw.";
			case "RESPONSE" -> "Het antwoord uit de Remeha-loginflow kon niet worden verwerkt. "
					+ "De containerlog vermeldt de stap en technische foutreden. Laat die controleren voordat je opnieuw valideert.";
			case "STORAGE" -> "De opslag is tijdelijk niet beschikbaar; de uitkomst kan onzeker zijn. Controleer de actuele status voordat je een actie herhaalt.";
			default -> "";
		};
	}

	private String collectionMessage(Outcome outcome) {
		return switch (outcome) {
			case WAITING -> "Wacht op toestemming of de volgende geplande collectie.";
			case DISABLED -> "Uitgeschakeld; geen nieuwe providerverzoeken.";
			case RUNNING -> "Collectie gestart; bij procesuitval geldt de vastgelegde leasewachttijd.";
			case SUCCESS -> "Laatste collectie succesvol opgeslagen; geen bewijs van actuele apparaatgezondheid.";
			case AUTHENTICATION -> "Gepauzeerd — expliciete hervalidatie nodig; geen automatische login.";
			case RATE_LIMIT -> "Remeha begrenst verzoeken; wacht op Retry-After of de lokale wachttijd.";
			case REMOTE, TRANSPORT -> "Provider tijdelijk niet beschikbaar; oudere snapshots zijn niet opnieuw vers.";
			case RESPONSE -> "Providerantwoord onbruikbaar; geen gedeeltelijke collectie opgeslagen.";
			case STORAGE -> "Opslaguitkomst onzeker of mislukt; geen nieuwe versheidsclaim.";
		};
	}
}
