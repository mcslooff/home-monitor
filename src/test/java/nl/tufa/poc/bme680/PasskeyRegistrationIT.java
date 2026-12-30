package nl.tufa.poc.bme680;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.web.context.support.StandardServletEnvironment;

import com.google.gson.JsonObject;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.CDPSession;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.AriaRole;

import nl.tufa.poc.bme680.identity.application.UserAdministrationService;
import nl.tufa.poc.bme680.identity.application.PasskeyFeatureService;
import nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.domain.port.PasskeyRepository;
import nl.tufa.poc.bme680.identity.infrastructure.web.PasskeyRegistrationSettings;
import nl.tufa.poc.bme680.identity.infrastructure.web.PasskeyLoginSettings;

/** Permitted registration/login flows, isolated HTTPS/CA/MariaDB and normal virtual authenticators. */
@ExtendWith(DatabaseFixtureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
class PasskeyRegistrationIT {
	private static final String BASE = "https://pai01.home:18443";
	private static final String KEYSTORE_PASSWORD = "disposable-fixture-only";
	private final String username = "passkey" + UUID.randomUUID().toString().replace("-", "");
	private final String password = UUID.randomUUID().toString();
	private final String administratorPassword = UUID.randomUUID().toString();
	private ConfigurableApplicationContext application;
	private DatabaseFixture database;
	private Playwright playwright;
	private Browser browser;
	private HttpUser owner;
	@TempDir
	private static Path work;

	@BeforeAll
	@Timeout(150)
	void start(DatabaseFixture fixture) {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.SETUP, () -> {
			assertTrue(fixture.isDisposable(), "Registration proof requires disposable MariaDB");
			database = fixture;
			prepareTlsAndIsolatedTrust();
			int mqttPort;
			try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
				mqttPort = socket.getLocalPort();
			}
			var environment = new StandardServletEnvironment();
			environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
			environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
			int port = mqttPort;
			application = new SpringApplicationBuilder(App.class, FixtureSettings.class)
					.web(WebApplicationType.SERVLET).environment(environment)
					.initializers(context -> TestPropertyValues.of(database.springProperties()).and(
							"server.address=127.0.0.1", "server.port=18443",
							"server.ssl.enabled=true", "server.ssl.key-store=" + work.resolve("fixture.p12").toUri(),
							"server.ssl.key-store-type=PKCS12", "server.ssl.key-store-password=" + KEYSTORE_PASSWORD,
							"server.servlet.session.cookie.secure=true", "passkeys.registration.enabled=true",
							"passkeys.login.enabled=true",
							"mqtt.broker.host=127.0.0.1", "mqtt.broker.port=" + port,
							"mqtt.consumer.enabled=false", "mqtt.producer.enabled=false",
							"camel.component.paho.broker-url=tcp://127.0.0.1:" + port,
							"BOOTSTRAP_ADMIN_USERNAME=fixture-admin", "BOOTSTRAP_ADMIN_PASSWORD=" + administratorPassword)
							.applyTo(context))
					.run("--spring.config.location=classpath:/application.yml", "--spring.config.import=",
							"--spring.config.additional-location=");
			var created = application.getBean(UserAdministrationService.class)
					.create(username, password, true, Set.of(Role.USER));
			owner = application.getBean(HttpUserRepository.class).findById(created.id()).orElseThrow();
			playwright = Playwright.create(new Playwright.CreateOptions().setEnv(Map.of(
					"PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1", "DEBUG", "", "PWDEBUG", "0")));
			browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true)
					.setEnv(Map.of("HOME", work.resolve("browser-home").toString(), "PATH", System.getenv("PATH"),
							"XDG_CONFIG_HOME", work.resolve("browser-home/.config").toString()))
					.setArgs(List.of("--host-resolver-rules=MAP pai01.home 127.0.0.1", "--no-proxy-server")));
		});
	}

	@AfterAll
	@Timeout(90)
	void stop() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.CLEANUP, () -> {
			try {
				if (playwright != null) {
					playwright.close();
				}
			} finally {
				try {
					if (application != null) {
						application.close();
					}
				} finally {
					if (database != null) {
						database.close();
					}
				}
			}
		});
	}

	@Test
	@Timeout(150)
	void testAdminCanPersistIndependentPasskeySwitchesWithoutJavascriptOrGenericConfirmation() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.PASSKEY_REGISTRATION, () -> {
			var features = application.getBean(PasskeyFeatureService.class);
			try (var context = browser.newContext(new Browser.NewContextOptions()
					.setIgnoreHTTPSErrors(false).setJavaScriptEnabled(false))) {
				var page = context.newPage();
				page.setDefaultTimeout(15000);
				login(page, "fixture-admin", administratorPassword, "/admin/ui");
				page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Passkeys instellen")).click();
				assertEquals(0, page.locator("input[name=confirmed]").count());
				page.locator("input[name=registrationEnabled]").uncheck();
				page.locator("#administratorPassword").fill(administratorPassword);
				page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Instellingen opslaan")).click();
				page.getByRole(AriaRole.STATUS).waitFor();
				assertEquals(false, features.current().registrationEnabled());
				assertEquals(true, features.current().loginEnabled());
				page.reload();
				assertEquals(false, page.locator("input[name=registrationEnabled]").isChecked());
				page.locator("input[name=loginEnabled]").uncheck();
				page.locator("#administratorPassword").fill(administratorPassword);
				page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Instellingen opslaan")).click();
				page.getByRole(AriaRole.STATUS).waitFor();
				assertEquals(false, features.current().loginEnabled());
				page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Mijn passkeys")).click();
				assertEquals(1, page.locator("#management-password").count());
				logout(page);
				assertEquals(0, page.locator("#passkey-login").count());
			} finally {
				var actor = application.getBean(HttpUserRepository.class).findByUsername("fixture-admin").orElseThrow();
				features.change(actor.id(), actor.sessionRevision(), administratorPassword,
						features.current().revision(), true, true);
			}
		});
	}

	@Test
	@Timeout(240)
	void testOwnRenameAndLossRevocationKeepPasswordFallbackWithAndWithoutJavascript() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.PASSKEY_REGISTRATION, () -> {
			for (boolean javascript : new boolean[]{true, false}) {
				String name = "manage" + UUID.randomUUID().toString().replace("-", "");
				String secret = UUID.randomUUID().toString();
				var account = application.getBean(UserAdministrationService.class).create(name, secret, true, Set.of(Role.USER));
				try (var setup = browser.newContext(new Browser.NewContextOptions().setIgnoreHTTPSErrors(false));
						var coverage = BrowserJavascriptCoverage.capture(setup)) {
					setup.addInitScript(conditionalUiFixture());
					var page = setup.newPage();
					login(page, name, secret, "/dashboard");
					var protocol = setup.newCDPSession(page);
					protocol.send("WebAuthn.enable");
					for (String label : List.of("Lost device fixture", "Remaining device fixture")) {
						String device = virtualDevice(protocol, true);
						try {
							register(page, secret, label);
						} finally {
							var remove = new JsonObject();
							remove.addProperty("authenticatorId", device);
							protocol.send("WebAuthn.removeVirtualAuthenticator", remove);
						}
					}
				}
				try (var context = browser.newContext(new Browser.NewContextOptions()
						.setIgnoreHTTPSErrors(false).setJavaScriptEnabled(javascript));
						var coverage = BrowserJavascriptCoverage.capture(context)) {
					var page = context.newPage();
					page.setDefaultTimeout(15000);
					login(page, name, secret, "/dashboard");
					page.navigate(BASE + "/account/passkeys");
					confirmManagement(page, secret);
					var lost = page.locator("li").filter(new com.microsoft.playwright.Locator.FilterOptions()
							.setHasText("Lost device fixture"));
					lost.getByRole(AriaRole.LINK, new com.microsoft.playwright.Locator.GetByRoleOptions().setName("Naam wijzigen…")).click();
					page.locator("#label").fill("Renamed device fixture");
					page.locator("#confirmed").check();
					page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Naam opslaan")).click();
					page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName("Mijn passkeys")).waitFor();
					assertTrue(page.locator("main").textContent().contains("Nog nooit gebruikt"));
					assertEquals(0, application.getBean(HttpUserRepository.class).findById(account.id()).orElseThrow().sessionRevision());
					for (String label : List.of("Renamed device fixture", "Remaining device fixture")) {
						page.locator("li").filter(new com.microsoft.playwright.Locator.FilterOptions().setHasText(label))
								.getByRole(AriaRole.LINK, new com.microsoft.playwright.Locator.GetByRoleOptions().setName("Passkey intrekken…")).click();
						page.locator("#confirmed").check();
						page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Bewust intrekken")).click();
						page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName("Aanmelden").setExact(true)).waitFor();
						login(page, name, secret, "/dashboard");
						page.navigate(BASE + "/account/passkeys");
						confirmManagement(page, secret);
					}
					assertTrue(page.locator("main").textContent().contains("Je hebt nog geen actieve passkeys"));
					assertEquals(2, application.getBean(HttpUserRepository.class).findById(account.id()).orElseThrow().sessionRevision());
				}
			}
		});
	}

	private void confirmManagement(com.microsoft.playwright.Page page, String secret) {
		page.locator("#management-password").fill(secret);
		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Beheer bevestigen")).click();
		page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName("Eigen passkeys").setExact(true)).waitFor();
	}

	@Test
	@Timeout(150)
	void testOwnUserRegistersTwoResidentVerifiedCredentialsWithoutChangingAccount() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.PASSKEY_REGISTRATION, () -> {
			try (var context = browser.newContext(new Browser.NewContextOptions().setIgnoreHTTPSErrors(false));
					var coverage = BrowserJavascriptCoverage.capture(context)) {
				long accountsBefore = application.getBean(HttpUserRepository.class).count();
				var page = context.newPage();
				page.setDefaultTimeout(15000);
				login(page);
				var protocol = context.newCDPSession(page);
				protocol.send("WebAuthn.enable");
				// Never export the virtual authenticator's credentials/private keys.
				page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Mijn passkeys")).click();
				assertEquals(1, page.locator("head title").count());
				assertTrue(page.title().contains("Home Monitor"));
				assertEquals(Boolean.TRUE, page.evaluate("window.isSecureContext"));
				page.locator("#passkey-password").fill(password);
				page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Wachtwoord bevestigen")).click();
				page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName("Eigen passkey toevoegen")).waitFor();
				for (String label : List.of("Telefoon fixture", "Tweede fixture")) {
					String device = virtualDevice(protocol, true);
					try {
						page.locator("#passkey-label").fill(label);
						page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Passkey toevoegen").setExact(true)).click();
						page.locator("#passkey-status").filter(new com.microsoft.playwright.Locator.FilterOptions()
								.setHasText("De passkey is opgeslagen.")).waitFor();
					} finally {
						var remove = new JsonObject();
						remove.addProperty("authenticatorId", device);
						protocol.send("WebAuthn.removeVirtualAuthenticator", remove);
					}
				}
				page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Actueel overzicht openen")).click();
				assertTrue(page.locator("main").textContent().contains("Telefoon fixture"));
				assertTrue(page.locator("main").textContent().contains("Tweede fixture"));
				var transaction = application.getBean(UserAdministrationTransaction.class);
				var keys = transaction.execute(() ->
						application.getBean(PasskeyRepository.class).findActive(owner.id()));
				assertEquals(2, keys.size());
				assertNotEquals(keys.get(0).credentialId(), keys.get(1).credentialId());
				assertEquals(keys.get(0).userHandle(), keys.get(1).userHandle());
				assertTrue(keys.stream().allMatch(key -> key.uvInitialized() && key.publicKey().size() > 0
						&& key.attestationObject().size() > 0 && key.lastUsedAt() == null));
				assertEquals(owner, application.getBean(HttpUserRepository.class).findById(owner.id()).orElseThrow());
				assertEquals(accountsBefore, application.getBean(HttpUserRepository.class).count());
				page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Afmelden")).click();
				page.waitForURL(BASE + "/login");
			}
		});
	}

	@Test
	@Timeout(90)
	void testRegistrationBrowserRefusalAndNetworkFailureExplainFallbackWithoutCredentialMutation() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.PASSKEY_REGISTRATION, () -> {
			try (var context = browser.newContext(new Browser.NewContextOptions().setIgnoreHTTPSErrors(false));
					var coverage = BrowserJavascriptCoverage.capture(context)) {
				var transaction = application.getBean(UserAdministrationTransaction.class);
				var before = transaction.execute(() -> application.getBean(PasskeyRepository.class).findActive(owner.id()));
				var page = context.newPage();
				page.setDefaultTimeout(15000);
				login(page);
				page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Mijn passkeys")).click();
				confirmManagement(page, password);
				// UI-only browser refusal: no credential material or cryptographic response is constructed.
				page.evaluate("""
						Object.defineProperty(navigator.credentials, 'create', { configurable: true,
						  value: async () => { throw new DOMException('Disposable UI refusal', 'NotAllowedError'); } });
						""");
				page.locator("#passkey-label").fill("Refused fixture");
				page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Passkey toevoegen").setExact(true)).click();
				page.locator("#passkey-status").filter(new com.microsoft.playwright.Locator.FilterOptions()
						.setHasText("De browser heeft de registratie niet toegestaan")).waitFor();
				assertTrue(page.locator("#passkey-status").textContent().contains("zonder certificaatwaarschuwing"));
				assertTrue(page.locator("#passkey-status").textContent().contains("wachtwoordlogin blijft bruikbaar"));
				assertTrue(page.locator("#passkey-cancel").isDisabled());
				page.route("**/webauthn/register/options", com.microsoft.playwright.Route::abort);
				page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Passkey toevoegen").setExact(true)).click();
				page.locator("#passkey-status").filter(new com.microsoft.playwright.Locator.FilterOptions()
						.setHasText("Geen verbinding of geen tijdig antwoord")).waitFor();
				assertEquals(before, transaction.execute(() -> application.getBean(PasskeyRepository.class).findActive(owner.id())));
				logout(page);
				login(page);
				logout(page);
			}
		});
	}

	@Test
	@Timeout(90)
	void testLoginBrowserRefusalAndNetworkFailureExplainFallbackWithoutCreatingSession() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.PASSKEY_LOGIN, () -> {
			try (var context = browser.newContext(new Browser.NewContextOptions().setIgnoreHTTPSErrors(false));
					var coverage = BrowserJavascriptCoverage.capture(context)) {
				var page = context.newPage();
				page.setDefaultTimeout(15000);
				page.navigate(BASE + "/login");
				page.evaluate("""
						Object.defineProperty(navigator.credentials, 'get', { configurable: true,
						  value: async () => { throw new DOMException('Disposable UI refusal', 'NotAllowedError'); } });
						""");
				page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Aanmelden met passkey")).click();
				page.locator("#passkey-login-status").filter(new com.microsoft.playwright.Locator.FilterOptions()
						.setHasText("geannuleerd of verlopen")).waitFor();
				assertTrue(page.locator("#passkey-login-status").textContent().contains("gebruik je wachtwoord"));
				assertTrue(page.url().endsWith("/login"));
				page.route("**/webauthn/authenticate/options", com.microsoft.playwright.Route::abort);
				page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Aanmelden met passkey")).click();
				page.locator("#passkey-login-status").filter(new com.microsoft.playwright.Locator.FilterOptions()
						.setHasText("Geen verbinding of geen tijdig antwoord")).waitFor();
				assertTrue(page.url().endsWith("/login"));
				login(page);
				logout(page);
			}
		});
	}

	@Test
	@Timeout(90)
	void testRegistrationUnconfirmedStorageResponseDoesNotRetryAndKeepsPasswordFallback() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.PASSKEY_REGISTRATION, () -> {
			try (var context = browser.newContext(new Browser.NewContextOptions().setIgnoreHTTPSErrors(false));
					var coverage = BrowserJavascriptCoverage.capture(context)) {
				var transaction = application.getBean(UserAdministrationTransaction.class);
				var before = transaction.execute(() -> application.getBean(PasskeyRepository.class).findActive(owner.id()));
				var page = context.newPage();
				page.setDefaultTimeout(15000);
				login(page);
				var protocol = context.newCDPSession(page);
				protocol.send("WebAuthn.enable");
				virtualDevice(protocol, true);
				page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Mijn passkeys")).click();
				confirmManagement(page, password);
				var completions = new java.util.concurrent.atomic.AtomicInteger();
				// Normal authenticator output, but only a mocked unavailable response.
				// Do not inspect/export its material or forward an altered protocol request.
				page.route("**/webauthn/register", route -> {
					completions.incrementAndGet();
					route.fulfill(new com.microsoft.playwright.Route.FulfillOptions()
							.setStatus(503).setContentType("application/json")
							.setBody("{\"message\":\"Disposable storage unavailable\"}"));
				});
				page.locator("#passkey-label").fill("Unconfirmed fixture");
				page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Passkey toevoegen").setExact(true)).click();
				page.locator("#passkey-status").filter(new com.microsoft.playwright.Locator.FilterOptions()
						.setHasText("De opslag is niet bevestigd")).waitFor();
				assertTrue(page.locator("#passkey-status").textContent().contains("registreer niet automatisch opnieuw"));
				assertEquals(before, transaction.execute(() -> application.getBean(PasskeyRepository.class).findActive(owner.id())));
				logout(page);
				login(page);
				logout(page);
				assertEquals(1, completions.get());
			}
		});
	}

	@Test
	@Timeout(60)
	void testMissingWebAuthnExplainsLimitWhilePasswordLoginAndNativeManagementRemainAvailable() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.FALLBACK, () -> {
			try (var context = browser.newContext(new Browser.NewContextOptions().setIgnoreHTTPSErrors(false));
					var coverage = BrowserJavascriptCoverage.capture(context)) {
				var page = context.newPage();
				page.setDefaultTimeout(15000);
				page.addInitScript("Object.defineProperty(window, 'PublicKeyCredential', { configurable: true, value: undefined });");
				page.navigate(BASE + "/login");
				assertTrue(page.locator("#passkey-login-support").textContent().contains("geen passkey gebruiken"));
				assertTrue(page.locator("#passkey-login").isDisabled());
				login(page);
				page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Mijn passkeys")).click();
				assertTrue(page.locator("#passkey-support").textContent().contains("geen passkey registreren"));
				assertTrue(page.locator("#passkey-password").isDisabled());
				confirmManagement(page, password);
				assertTrue(page.locator("#passkey-label").isDisabled());
				logout(page);
			}
		});
	}

	@Test
	@Timeout(90)
	void testUserCanCancelAuthenticatorPromptWithoutAddingCredential() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.PASSKEY_REGISTRATION, () -> {
			try (var context = browser.newContext(new Browser.NewContextOptions().setIgnoreHTTPSErrors(false));
					var coverage = BrowserJavascriptCoverage.capture(context)) {
				var transaction = application.getBean(UserAdministrationTransaction.class);
				int before = transaction.execute(() ->
						application.getBean(PasskeyRepository.class).findActive(owner.id()).size());
				var page = context.newPage();
				page.setDefaultTimeout(15000);
				login(page);
				var protocol = context.newCDPSession(page);
				protocol.send("WebAuthn.enable");
				virtualDevice(protocol, false);
				page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Mijn passkeys")).click();
				page.locator("#passkey-password").fill(password);
				page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Wachtwoord bevestigen")).click();
				page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName("Eigen passkey toevoegen")).waitFor();
				page.locator("#passkey-label").fill("Geannuleerde fixture");
				page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Passkey toevoegen").setExact(true)).click();
				page.locator("#passkey-status").filter(new com.microsoft.playwright.Locator.FilterOptions()
						.setHasText("Volg de aanwijzingen")).waitFor();
				page.waitForResponse(response -> response.url().equals(BASE + "/account/passkeys/cancel")
						&& response.status() == 200,
						() -> page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Annuleren")).click());
				page.locator("#passkey-status").filter(new com.microsoft.playwright.Locator.FilterOptions()
						.setHasText("geannuleerd")).waitFor();
				assertEquals(before, transaction.execute(() ->
						application.getBean(PasskeyRepository.class).findActive(owner.id()).size()));
			}
		});
	}

	@Test
	@Timeout(240)
	void testPasskeyLoginUsesSharedSessionAndCurrentRolesForUserAdminAndCombinedAccounts() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.PASSKEY_LOGIN, () -> {
			for (Set<Role> roles : List.of(Set.of(Role.USER), Set.of(Role.ADMIN), Set.of(Role.USER, Role.ADMIN))) {
				String name = "login" + UUID.randomUUID().toString().replace("-", "");
				String secret = UUID.randomUUID().toString();
				var account = application.getBean(UserAdministrationService.class).create(name, secret, true, roles);
				var unchanged = application.getBean(HttpUserRepository.class).findById(account.id()).orElseThrow();
					String landing = roles.contains(Role.USER) ? "/dashboard" : "/admin/ui";
					try (var context = browser.newContext(new Browser.NewContextOptions().setIgnoreHTTPSErrors(false));
							var coverage = BrowserJavascriptCoverage.capture(context)) {
						context.addInitScript(conditionalUiFixture());
					var page = context.newPage();
					page.setDefaultTimeout(15000);
					login(page, name, secret, landing);
					var protocol = context.newCDPSession(page);
					protocol.send("WebAuthn.enable");
					String device = virtualDevice(protocol, true, roles.size() == 2);
					register(page, secret, "Login fixture");
					logout(page);
					String anonymousId = context.cookies().stream().filter(cookie -> cookie.name.equals("JSESSIONID"))
							.findFirst().orElseThrow().value;
					String oldCsrf = page.locator("meta[name='_csrf']").getAttribute("content");
					boolean combined = roles.size() == 2;
					String requested = combined ? "/admin/ui/users" : "/dashboard";
					page.navigate(BASE + "/login?next=" + java.net.URLEncoder.encode(requested, java.nio.charset.StandardCharsets.UTF_8));
					page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Aanmelden met passkey")).click();
					page.waitForURL(BASE + (combined ? requested : landing));
					var cookie = context.cookies().stream().filter(item -> item.name.equals("JSESSIONID")).findFirst().orElseThrow();
					assertNotEquals(anonymousId, cookie.value);
					assertEquals("/", cookie.path);
					assertTrue(cookie.secure && cookie.httpOnly);
					assertEquals(com.microsoft.playwright.options.SameSiteAttribute.LAX, cookie.sameSite);
					assertNotEquals(oldCsrf, page.locator("meta[name='_csrf']").getAttribute("content"));
					var transaction = application.getBean(UserAdministrationTransaction.class);
					var keys = transaction.execute(() ->
							application.getBean(PasskeyRepository.class).findActive(account.id()));
					assertEquals(1, keys.size());
					assertTrue(keys.getFirst().lastUsedAt() != null && keys.getFirst().uvInitialized());
					assertTrue(keys.getFirst().version() > 0);
					assertEquals(combined, keys.getFirst().backupEligible());
					assertEquals(unchanged, application.getBean(HttpUserRepository.class).findById(account.id()).orElseThrow());
					logout(page);
					// The same resident credential remains usable after ordinary password reset.
					application.getBean(UserAdministrationService.class).resetPassword(account.id(), UUID.randomUUID().toString());
					if (combined) {
						// Normal backup-state transition on this disposable authenticator,
						// not a response override or private-key export.
						var backedUp = new JsonObject();
						backedUp.addProperty("authenticatorId", device);
						// CDP binary fields use standard Base64, unlike WebAuthn JSON's Base64url.
						backedUp.addProperty("credentialId", java.util.Base64.getEncoder()
								.encodeToString(keys.getFirst().credentialId().bytes()));
						backedUp.addProperty("backupState", true);
						protocol.send("WebAuthn.setCredentialProperties", backedUp);
					}
					page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Aanmelden met passkey")).click();
					page.waitForURL(BASE + landing);
					assertEquals(combined, transaction.execute(() ->
							application.getBean(PasskeyRepository.class).findActive(account.id())).getFirst().backupState());
					logout(page);
				}
			}
		});
	}

	@Test
	@Timeout(90)
	void testAnonymousUserCanCancelPasskeyPromptAndUsePasswordInstead() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.PASSKEY_LOGIN, () -> {
			try (var context = browser.newContext(new Browser.NewContextOptions().setIgnoreHTTPSErrors(false));
					var coverage = BrowserJavascriptCoverage.capture(context)) {
				var page = context.newPage();
				page.setDefaultTimeout(15000);
				page.navigate(BASE + "/login");
				var protocol = context.newCDPSession(page);
				protocol.send("WebAuthn.enable");
				virtualDevice(protocol, false);
				page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Aanmelden met passkey")).click();
				page.locator("#passkey-login-status").filter(new com.microsoft.playwright.Locator.FilterOptions()
						.setHasText("Volg de aanwijzingen")).waitFor();
				page.waitForResponse(response -> response.url().equals(BASE + "/webauthn/authenticate/cancel")
						&& response.status() == 200,
						() -> page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Annuleren")).click());
				page.locator("#passkey-login-status").filter(new com.microsoft.playwright.Locator.FilterOptions()
						.setHasText("geannuleerd")).waitFor();
				login(page);
				logout(page);
			}
		});
	}

	@Test
	@Timeout(60)
	void testPasswordLoginWithoutJavascriptRemainsUsableAndExplainsRegistrationLimit() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.FALLBACK, () -> {
			try (var context = browser.newContext(new Browser.NewContextOptions()
					.setIgnoreHTTPSErrors(false).setJavaScriptEnabled(false))) {
				var page = context.newPage();
				page.setDefaultTimeout(15000);
				page.navigate(BASE + "/login");
				assertTrue(page.locator("main").textContent().contains("Passkeyaanmelding vereist JavaScript"));
				assertTrue(page.locator("#passkey-login").isDisabled());
				login(page);
				page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Mijn passkeys")).click();
				assertTrue(page.locator("main").textContent().contains("Passkeyregistratie vereist JavaScript"));
				assertTrue(page.locator("#passkey-password").isDisabled());
			}
		});
	}

	private void login(Page page) {
		login(page, username, password, "/dashboard");
	}

	@Test
	@Timeout(120)
	void testPassiveAutofillCanSwitchToExplicitLoginWithoutOverlappingCeremonies() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.PASSKEY_LOGIN, () -> {
			String name = "autofill" + UUID.randomUUID().toString().replace("-", "");
			String secret = UUID.randomUUID().toString();
			application.getBean(UserAdministrationService.class).create(name, secret, true, Set.of(Role.USER));
			try (var context = browser.newContext(new Browser.NewContextOptions().setIgnoreHTTPSErrors(false));
					var coverage = BrowserJavascriptCoverage.capture(context)) {
				context.addInitScript(conditionalUiFixture());
				var page = context.newPage();
				page.setDefaultTimeout(15000);
				login(page, name, secret, "/dashboard");
				var protocol = context.newCDPSession(page);
				protocol.send("WebAuthn.enable");
				virtualDevice(protocol, true);
				register(page, secret, "Autofill switching fixture");
				logout(page);
				page.waitForFunction("window.loginAutofillWaiting === true");
				assertEquals("username webauthn", page.locator("#username").getAttribute("autocomplete"));
				assertEquals(true, page.evaluate("window.loginAutofillUnrestricted"));
				assertEquals(true, page.locator("#passkey-login-cancel").isHidden());
				assertEquals(false, page.locator("#passkey-login").isDisabled());
				assertEquals("", page.locator("#passkey-login-status").textContent());
				var events = new java.util.ArrayList<String>();
				page.onRequest(request -> {
					if (request.url().contains("/webauthn/authenticate/")) {
						events.add(request.url().endsWith("/cancel") ? "cancel" : "options");
					}
				});
				page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Aanmelden met passkey")).click();
				page.waitForURL(BASE + "/dashboard");
				assertEquals(List.of("cancel", "options"), events);
				logout(page);
			}
		});
	}

	@Test
	@Timeout(90)
	void testPassiveAutofillStopsBeforeExpiryWithoutPollingAndAllowsFreshExplicitAttempt() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.PASSKEY_LOGIN, () -> {
			try (var context = browser.newContext(new Browser.NewContextOptions().setIgnoreHTTPSErrors(false));
					var coverage = BrowserJavascriptCoverage.capture(context)) {
				context.addInitScript(conditionalUiFixture());
				var page = context.newPage();
				page.setDefaultTimeout(15000);
				var options = new java.util.concurrent.atomic.AtomicInteger();
				page.onRequest(request -> {
					if (request.url().contains("/webauthn/authenticate/options")) options.incrementAndGet();
				});
				page.navigate(BASE + "/login");
				page.waitForFunction("window.loginAutofillWaiting === true");
				assertEquals(1, options.get());
				// Invoke only the UI timer; no server clock, assertion or protocol data is modified.
				page.evaluate("window.expireLoginAutofill()");
				page.locator("#passkey-login-status").filter(new com.microsoft.playwright.Locator.FilterOptions()
						.setHasText("verlopen")).waitFor();
				page.waitForFunction("!document.getElementById('passkey-login').disabled");
				assertEquals(1, options.get(), "No timer-based renewal");
				page.evaluate("""
						Object.defineProperty(navigator.credentials, 'get', { configurable: true,
						  value: async () => { throw new DOMException('Disposable UI cancellation', 'NotAllowedError'); } });
						""");
				page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Aanmelden met passkey")).click();
				page.locator("#passkey-login-status").filter(new com.microsoft.playwright.Locator.FilterOptions()
						.setHasText("geannuleerd of verlopen")).waitFor();
				assertEquals(2, options.get(), "Explicit action obtains fresh options");
				login(page);
				logout(page);
			}
		});
	}

	@Test
	@Timeout(120)
	void testUnconfirmedLoginResponseOffersSessionCheckWithoutResubmittingAssertion() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.PASSKEY_LOGIN, () -> {
			String name = "uncertain" + UUID.randomUUID().toString().replace("-", "");
			String secret = UUID.randomUUID().toString();
			application.getBean(UserAdministrationService.class).create(name, secret, true, Set.of(Role.USER));
			try (var context = browser.newContext(new Browser.NewContextOptions().setIgnoreHTTPSErrors(false));
					var coverage = BrowserJavascriptCoverage.capture(context)) {
				context.addInitScript(conditionalUiFixture());
				var page = context.newPage();
				page.setDefaultTimeout(15000);
				login(page, name, secret, "/dashboard");
				var protocol = context.newCDPSession(page);
				protocol.send("WebAuthn.enable");
				virtualDevice(protocol, true);
				register(page, secret, "Unconfirmed login fixture");
				logout(page);
				var completions = new java.util.concurrent.atomic.AtomicInteger();
				page.onRequest(request -> {
					if (request.url().endsWith("/login/webauthn")) completions.incrementAndGet();
				});
				// Normal browser transport, trusted TLS, unchanged authenticator/server
				// processing and cookies. Lose only the UI's confirmation after headers.
				page.evaluate("""
						(() => {
						  const original = window.fetch.bind(window);
						  window.fetch = async (...args) => {
						    const response = await original(...args);
						    if (String(args[0]).endsWith('/login/webauthn'))
						      throw new TypeError('Disposable confirmation unavailable');
						    return response;
						  };
						})();
						""");
				page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Aanmelden met passkey")).click();
				page.locator("#passkey-login-recovery").waitFor();
				assertEquals("Aanmeldstatus controleren", page.locator("#passkey-login-recovery").textContent());
				assertTrue(page.locator("#passkey-login").isDisabled());
				assertTrue(page.locator("#login-form button[type=submit]").isDisabled());
				page.locator("#passkey-login-recovery").click();
				page.waitForURL(BASE + "/dashboard");
				assertEquals(1, completions.get());
				logout(page);
			}
		});
	}

	private String conditionalUiFixture() {
		// Headless autofill selection is not OS/provider acceptance. Stub only the
		// pending UI interaction; explicit login still uses the normal authenticator.
		return """
				(() => {
				  if (!window.PublicKeyCredential || !navigator.credentials) return;
				  Object.defineProperty(PublicKeyCredential, 'getClientCapabilities', {
				    configurable: true, value: async () => ({conditionalGet:true}) });
				  const nativeGet = navigator.credentials.get.bind(navigator.credentials);
				  Object.defineProperty(navigator.credentials, 'get', { configurable:true, value: options => {
				    if (options.mediation !== 'conditional') return nativeGet(options);
				    window.loginAutofillWaiting = true;
				    window.loginAutofillUnrestricted = options.publicKey.allowCredentials === undefined;
				    return new Promise((resolve,reject) => options.signal.addEventListener('abort',
				      () => reject(new DOMException('UI interaction ended', 'AbortError')), {once:true}));
				  }});
				  const nativeTimeout = window.setTimeout.bind(window);
				  window.setTimeout = (callback, delay, ...args) => {
				    if (delay === 110000) window.expireLoginAutofill = callback;
				    return nativeTimeout(callback, delay, ...args);
				  };
				})();
				""";
	}

	private void login(Page page, String name, String secret, String landing) {
		var response = page.navigate(BASE + "/login");
		assertEquals(200, response.status());
		page.locator("#username").fill(name);
		page.locator("#password").fill(secret);
		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Aanmelden").setExact(true)).click();
		page.waitForURL(BASE + landing);
	}

	private void register(Page page, String secret, String label) {
		page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Mijn passkeys")).click();
		page.locator("#passkey-password").fill(secret);
		// A repeated registration already has the heading on the old page.
		// Wait for the confirmation's actual reload, not that stale heading.
		var reloaded = new java.util.concurrent.atomic.AtomicBoolean();
		java.util.function.Consumer<Page> loaded = ignored -> reloaded.set(true);
		page.onLoad(loaded);
		try {
			page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Wachtwoord bevestigen")).click();
			page.waitForCondition(reloaded::get);
		} finally {
			page.offLoad(loaded);
		}
		page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName("Eigen passkey toevoegen")).waitFor();
		page.locator("#passkey-label").fill(label);
		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Passkey toevoegen").setExact(true)).click();
		try {
			page.locator("#passkey-status").filter(new com.microsoft.playwright.Locator.FilterOptions()
					.setHasText("De passkey is opgeslagen.")).waitFor();
		} catch (com.microsoft.playwright.TimeoutError failure) {
			// Only fixed categories from this known UI element, no DOM/driver dumps,
			// labels, submitted passwords or authenticator data in test diagnostics.
			String status = page.locator("#passkey-status").textContent();
			String category = status.contains("browser") ? "BROWSER"
					: status.contains("opslag") ? "STORAGE"
					: status.contains("bevestig") ? "CONFIRMATION"
					: status.contains("verbinding") ? "TRANSPORT"
					: status.contains("voorbereid") ? "PREPARING" : "OTHER";
			System.err.println("Disposable registration UI did not finish: " + category);
			throw failure;
		}
	}

	private void logout(Page page) {
		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Afmelden")).click();
		page.waitForURL(BASE + "/login");
	}

	private static String virtualDevice(CDPSession protocol, boolean automaticPresence) {
		return virtualDevice(protocol, automaticPresence, false);
	}

	private static String virtualDevice(CDPSession protocol, boolean automaticPresence, boolean backupEligible) {
		var options = new JsonObject();
		options.addProperty("protocol", "ctap2");
		options.addProperty("transport", "internal");
		options.addProperty("hasResidentKey", true);
		options.addProperty("hasUserVerification", true);
		options.addProperty("isUserVerified", true);
		options.addProperty("automaticPresenceSimulation", automaticPresence);
		options.addProperty("defaultBackupEligibility", backupEligible);
		options.addProperty("defaultBackupState", false);
		var params = new JsonObject();
		params.add("options", options);
		return protocol.send("WebAuthn.addVirtualAuthenticator", params).get("authenticatorId").getAsString();
	}

	private void prepareTlsAndIsolatedTrust() throws Exception {
		Files.setPosixFilePermissions(work, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
		run("openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-sha256", "-days", "2",
				"-subj", "/CN=Disposable passkey fixture CA", "-keyout", "ca.key", "-out", "ca.pem",
				"-addext", "basicConstraints=critical,CA:TRUE", "-addext", "keyUsage=critical,keyCertSign,cRLSign");
		run("openssl", "req", "-newkey", "rsa:2048", "-nodes", "-subj", "/CN=pai01.home",
				"-keyout", "leaf.key", "-out", "leaf.csr");
		Files.writeString(work.resolve("leaf.ext"), """
				subjectAltName=DNS:pai01.home
				basicConstraints=critical,CA:FALSE
				keyUsage=critical,digitalSignature,keyEncipherment
				extendedKeyUsage=serverAuth
				""");
		run("openssl", "x509", "-req", "-in", "leaf.csr", "-CA", "ca.pem", "-CAkey", "ca.key",
				"-CAcreateserial", "-out", "leaf.pem", "-days", "2", "-sha256", "-extfile", "leaf.ext");
		run("openssl", "pkcs12", "-export", "-in", "leaf.pem", "-inkey", "leaf.key", "-certfile", "ca.pem",
				"-out", "fixture.p12", "-passout", "pass:" + KEYSTORE_PASSWORD);
		Path nss = work.resolve("browser-home/.pki/nssdb");
		Files.createDirectories(nss);
		run("certutil", "-N", "-d", "sql:" + nss, "--empty-password");
		run("certutil", "-A", "-d", "sql:" + nss, "-n", "disposable-passkey-ca", "-t", "C,,",
				"-i", work.resolve("ca.pem").toString());
	}

	private void run(String... command) throws Exception {
		var process = new ProcessBuilder(command).directory(work.toFile())
				.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
		if (!process.waitFor(20, TimeUnit.SECONDS)) {
			process.destroyForcibly();
			throw new IllegalStateException("Disposable fixture tool timed out");
		}
		assertEquals(0, process.exitValue(), "Disposable TLS/NSS setup failed");
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class FixtureSettings {
		@Bean
		@Primary
		PasskeyRegistrationSettings fixturePasskeyRegistrationSettings(PasskeyFeatureService features) {
			return new PasskeyRegistrationSettings(features::registrationEnabled, BASE);
		}

		@Bean
		@Primary
		PasskeyLoginSettings fixturePasskeyLoginSettings(PasskeyFeatureService features) {
			return new PasskeyLoginSettings(features::loginEnabled, BASE);
		}
	}
}
