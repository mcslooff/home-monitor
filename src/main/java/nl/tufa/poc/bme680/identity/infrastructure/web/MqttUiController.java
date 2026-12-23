package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.application.MqttAdministrationService;
import nl.tufa.poc.bme680.identity.application.MqttGrantOption;
import nl.tufa.poc.bme680.identity.application.MqttManagementException;
import nl.tufa.poc.bme680.identity.application.MqttManagementException.Reason;
import nl.tufa.poc.bme680.identity.domain.model.MqttGrant.Permission;
import nl.tufa.poc.bme680.identity.domain.model.MqttIdentity.Kind;
import nl.tufa.poc.bme680.security.BrowserResponses;

@Controller
@RequestMapping("/admin/ui/mqtt-identities")
@RequiredArgsConstructor
public class MqttUiController {
	private static final String ROOT = "/admin/ui/mqtt-identities";
	private final MqttAdministrationService mqtt;
	private final MqttFormNonces nonces;

	@ModelAttribute("overview")
	public AccountOverview overview(HttpServletRequest request) {
		return AccountOverview.from(request, AccountOverview.Section.MQTT);
	}

	@GetMapping
	public String list(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "") String kind,
			@RequestParam(defaultValue = "") String status, @RequestParam(defaultValue = "") String result,
			Model model, HttpServletRequest request) {
		String search = q.strip().toLowerCase(Locale.ROOT);
		model.addAttribute("identities", mqtt.list().stream()
				.filter(identity -> identity.username().toLowerCase(Locale.ROOT).contains(search)
						|| identity.deviceId() != null && identity.deviceId().toLowerCase(Locale.ROOT).contains(search))
				.filter(identity -> kind.isEmpty() || identity.kind().name().equals(kind))
				.filter(identity -> status.isEmpty() || (identity.enabled() ? "enabled" : "disabled").equals(status))
				.toList());
		model.addAttribute("q", q);
		model.addAttribute("kind", kind);
		model.addAttribute("status", status);
		model.addAttribute("notice", switch (result) {
			case "created" -> "Het MQTT-account is aangemaakt. Controleer de verbindingsgegevens van betrokken clients.";
			case "rotated" -> "Het verbindingsgeheim is vervangen. Werk het geheim en de client-ID's handmatig bij.";
			case "enabled" -> "De accountstatus is bijgewerkt. Controleer de actuele client-ID's.";
			case "granted" -> "Het toegangsrecht is toegevoegd. Werk indien nodig de externe clientconfiguratie bij.";
			case "revoked" -> "Het toegangsrecht is ingetrokken. Controleer ook de client-ID's van getroffen serviceaccounts.";
			case "deleted" -> "Het account is verwijderd. Controleer de verbindingsgegevens van getroffen serviceaccounts.";
			default -> null;
		});
		return view("list", request);
	}

	@GetMapping("/{id}")
	public String detail(@PathVariable long id, @RequestParam(defaultValue = "") String result,
			Model model, HttpServletRequest request) {
		model.addAttribute("notice", switch (result) {
			case "enabled" -> "De accountstatus is bijgewerkt. Controleer de actuele client-ID's hieronder.";
			case "granted" -> "Het toegangsrecht is toegevoegd. Werk indien nodig de externe clientconfiguratie bij.";
			case "revoked" -> "Het toegangsrecht is ingetrokken. Controleer ook de client-ID's van getroffen serviceaccounts.";
			default -> null;
		});
		model.addAttribute("identity", mqtt.get(id));
		model.addAttribute("options", mqtt.grantOptions(id));
		model.addAttribute("statusNonce", nonces.issue(request.getSession(), "enabled:" + id));
		model.addAttribute("grantNonce", nonces.issue(request.getSession(), "grant:" + id));
		model.addAttribute("revokeNonce", nonces.issue(request.getSession(), "revoke:" + id));
		return view("detail", request);
	}

	@GetMapping({"/new-device", "/new-service"})
	public String newIdentity(Model model, HttpServletRequest request) {
		boolean device = request.getServletPath().endsWith("/new-device")
				|| request.getRequestURI().endsWith("/new-device");
		model.addAttribute("device", device);
		return view("new", request);
	}

	@PostMapping("/prepare-device")
	public String prepareDevice(@RequestParam String username, @RequestParam String deviceId,
			Model model, HttpServletRequest request) {
		if (!validateNewIdentity(username, deviceId, true, model)) {
			return "admin/mqtt/new";
		}
		var grant = mqtt.previewDeviceGrant(deviceId);
		model.addAttribute("previewGrants", List.of(grant));
		model.addAttribute("services", mqtt.list().stream().filter(identity -> identity.kind() == Kind.SERVICE).toList());
		return provisionConfirmation("devices", username, deviceId, model, request);
	}

	@PostMapping("/prepare-service")
	public String prepareService(@RequestParam String username, Model model, HttpServletRequest request) {
		if (!validateNewIdentity(username, "", false, model)) {
			return "admin/mqtt/new";
		}
		model.addAttribute("previewGrants", mqtt.previewServiceGrants());
		model.addAttribute("services", List.of());
		return provisionConfirmation("services", username, "", model, request);
	}

	private String provisionConfirmation(String operation, String username, String deviceId,
			Model model, HttpServletRequest request) {
		model.addAttribute("operation", operation);
		model.addAttribute("username", username);
		model.addAttribute("deviceId", deviceId);
		model.addAttribute("nonce", nonces.issue(request.getSession(), operation + ":" + username + ":" + deviceId));
		// Credential forms are deliberately ordinary full-page POSTs, never hx-post.
		return "admin/mqtt/provision";
	}

	@PostMapping("/devices")
	public String createDevice(@RequestParam String username, @RequestParam String deviceId,
			@RequestParam String nonce, @RequestParam(defaultValue = "false") boolean confirmed,
			Model model, HttpServletRequest request) {
		nonces.consume(request.getSession(), nonce, "devices:" + username + ":" + deviceId);
		requireConfirmation(confirmed);
		requireOrdinaryPost(request);
		model.addAttribute("issued", mqtt.createDevice(username, deviceId));
		model.addAttribute("issuedResult", "created");
		return "admin/mqtt/issued";
	}

	@PostMapping("/services")
	public String createService(@RequestParam String username, @RequestParam String nonce,
			@RequestParam(defaultValue = "false") boolean confirmed, Model model, HttpServletRequest request) {
		nonces.consume(request.getSession(), nonce, "services:" + username + ":");
		requireConfirmation(confirmed);
		requireOrdinaryPost(request);
		model.addAttribute("issued", mqtt.createService(username));
		model.addAttribute("issuedResult", "created");
		return "admin/mqtt/issued";
	}

	@GetMapping("/{id}/rotate")
	public String rotateForm(@PathVariable long id, Model model, HttpServletRequest request) {
		return confirmation(id, "credentials", model, request);
	}

	@GetMapping("/{id}/delete")
	public String deleteForm(@PathVariable long id, Model model, HttpServletRequest request) {
		var identity = mqtt.get(id);
		String topic = "sensors/" + identity.deviceId() + "/measur";
		model.addAttribute("affectedServices", identity.kind() == Kind.DEVICE ? mqtt.list().stream()
				.filter(service -> service.kind() == Kind.SERVICE
						&& service.grants().stream().anyMatch(grant -> grant.topic().equals(topic))).toList() : List.of());
		return confirmation(id, "delete", model, request);
	}

	private String confirmation(long id, String operation, Model model, HttpServletRequest request) {
		model.addAttribute("identity", mqtt.get(id));
		model.addAttribute("operation", operation);
		model.addAttribute("nonce", nonces.issue(request.getSession(), operation + ":" + id));
		return view("confirm", request);
	}

	@PostMapping("/{id}/credentials")
	public String rotate(@PathVariable long id, @RequestParam String nonce,
			@RequestParam(defaultValue = "false") boolean confirmed, Model model, HttpServletRequest request) {
		nonces.consume(request.getSession(), nonce, "credentials:" + id);
		requireConfirmation(confirmed);
		requireOrdinaryPost(request);
		model.addAttribute("issued", mqtt.rotate(id));
		model.addAttribute("issuedResult", "rotated");
		return "admin/mqtt/issued";
	}

	@PostMapping("/{id}/enabled")
	public ResponseEntity<Void> enabled(@PathVariable long id, @RequestParam String nonce,
			@RequestParam boolean enabled, @RequestParam(defaultValue = "false") boolean confirmed,
			HttpServletRequest request) {
		nonces.consume(request.getSession(), nonce, "enabled:" + id);
		requireConfirmation(confirmed);
		mqtt.setEnabled(id, enabled);
		return redirect(request, ROOT + "/" + id + "?result=enabled");
	}

	@PostMapping("/{id}/grants/add")
	public ResponseEntity<Void> grant(@PathVariable long id, @RequestParam String nonce,
			@RequestParam String grant, @RequestParam(defaultValue = "false") boolean confirmed, HttpServletRequest request) {
		nonces.consume(request.getSession(), nonce, "grant:" + id);
		requireConfirmation(confirmed);
		var choice = parseGrant(grant);
		mqtt.grant(id, choice.deviceId(), choice.permission());
		return redirect(request, ROOT + "/" + id + "?result=granted");
	}

	@PostMapping("/{id}/grants/revoke")
	public ResponseEntity<Void> revoke(@PathVariable long id, @RequestParam String nonce,
			@RequestParam String grant, @RequestParam(defaultValue = "false") boolean confirmed, HttpServletRequest request) {
		nonces.consume(request.getSession(), nonce, "revoke:" + id);
		requireConfirmation(confirmed);
		var choice = parseGrant(grant);
		mqtt.revoke(id, choice.deviceId(), choice.permission());
		return redirect(request, ROOT + "/" + id + "?result=revoked");
	}

	@PostMapping("/{id}/delete")
	public ResponseEntity<Void> delete(@PathVariable long id, @RequestParam String nonce,
			@RequestParam String username, @RequestParam(defaultValue = "false") boolean confirmed, HttpServletRequest request) {
		nonces.consume(request.getSession(), nonce, "delete:" + id);
		requireConfirmation(confirmed);
		if (!mqtt.get(id).username().equals(username)) {
			throw new MqttManagementException(Reason.INVALID_REQUEST, "De ingevoerde accountnaam komt niet overeen.");
		}
		mqtt.delete(id);
		return redirect(request, ROOT + "?result=deleted");
	}

	private static MqttGrantOption parseGrant(String value) {
		String[] parts = value.split(":", -1);
		try {
			if (parts.length == 2 && parts[0].matches("[A-Za-z0-9_-]{1,64}")) {
				return new MqttGrantOption(parts[0], Permission.valueOf(parts[1]), "sensors/" + parts[0] + "/measur");
			}
		} catch (IllegalArgumentException ignored) {
			// Never echo rejected input.
		}
		throw new MqttManagementException(Reason.INVALID_REQUEST, "Kies een exact toegestaan meettopic en recht.");
	}

	private static boolean validateNewIdentity(String username, String deviceId, boolean device, Model model) {
		var errors = new LinkedHashMap<String, String>();
		if (!username.matches("[A-Za-z0-9_.@-]{1,64}")) {
			errors.put("username", "Gebruik 1–64 letters, cijfers of de tekens _ . @ -.");
		}
		if (device && !deviceId.matches("[A-Za-z0-9_-]{1,64}")) {
			errors.put("deviceId", "Gebruik 1–64 letters, cijfers, een onderstrepingsteken of koppelteken.");
		}
		model.addAttribute("device", device);
		model.addAttribute("username", username);
		model.addAttribute("deviceId", deviceId);
		model.addAttribute("errors", errors);
		return errors.isEmpty();
	}

	private static void requireConfirmation(boolean confirmed) {
		if (!confirmed) {
			throw new MqttManagementException(Reason.INVALID_REQUEST, "Bevestig de getoonde gevolgen eerst.");
		}
	}

	private static void requireOrdinaryPost(HttpServletRequest request) {
		if (BrowserResponses.isFragment(request)) {
			throw new MqttManagementException(Reason.INVALID_REQUEST, "Gebruik het gewone uitgifteformulier, niet HTMX.");
		}
	}

	private static String view(String name, HttpServletRequest request) {
		return "admin/mqtt/" + name + (BrowserResponses.isFragment(request) ? " :: content" : "");
	}

	private static ResponseEntity<Void> redirect(HttpServletRequest request, String path) {
		String location = request.getContextPath() + AccountOverview.from(request, AccountOverview.Section.MQTT).afterSuccess(path);
		return BrowserResponses.isFragment(request) ? ResponseEntity.ok().header("HX-Redirect", location).build()
				: ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create(location)).build();
	}
}
