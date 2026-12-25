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
import nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.domain.port.PasskeyRepository;
import nl.tufa.poc.bme680.identity.infrastructure.web.PasskeyRegistrationSettings;

/** Positive registration only, isolated HTTPS/CA/MariaDB and a normal virtual authenticator. */
@ExtendWith(DatabaseFixtureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
class PasskeyRegistrationIT {
	private static final String BASE = "https://pai01.home:18443";
	private static final String KEYSTORE_PASSWORD = "disposable-fixture-only";
	private final String username = "passkey" + UUID.randomUUID().toString().replace("-", "");
	private final String password = UUID.randomUUID().toString();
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
							"mqtt.broker.host=127.0.0.1", "mqtt.broker.port=" + port,
							"mqtt.consumer.enabled=false", "mqtt.producer.enabled=false",
							"camel.component.paho.broker-url=tcp://127.0.0.1:" + port,
							"BOOTSTRAP_ADMIN_USERNAME=fixture-admin", "BOOTSTRAP_ADMIN_PASSWORD=" + UUID.randomUUID())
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
	void testOwnUserRegistersTwoResidentVerifiedCredentialsWithoutChangingAccount() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.PASSKEY_REGISTRATION, () -> {
			try (var context = browser.newContext(new Browser.NewContextOptions().setIgnoreHTTPSErrors(false))) {
				var page = context.newPage();
				page.setDefaultTimeout(15000);
				login(page);
				var protocol = context.newCDPSession(page);
				protocol.send("WebAuthn.enable");
				// Never export the virtual authenticator's credentials/private keys.
				page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Mijn passkeys")).click();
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
				assertEquals(2, application.getBean(HttpUserRepository.class).count());
				page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Afmelden")).click();
				page.waitForURL(BASE + "/login");
			}
		});
	}

	@Test
	@Timeout(90)
	void testUserCanCancelAuthenticatorPromptWithoutAddingCredential() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.PASSKEY_REGISTRATION, () -> {
			try (var context = browser.newContext(new Browser.NewContextOptions().setIgnoreHTTPSErrors(false))) {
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
	@Timeout(60)
	void testPasswordLoginWithoutJavascriptRemainsUsableAndExplainsRegistrationLimit() {
		BrowserSmokeChecks.run(BrowserSmokeChecks.Step.FALLBACK, () -> {
			try (var context = browser.newContext(new Browser.NewContextOptions()
					.setIgnoreHTTPSErrors(false).setJavaScriptEnabled(false))) {
				var page = context.newPage();
				page.setDefaultTimeout(15000);
				login(page);
				page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Mijn passkeys")).click();
				assertTrue(page.locator("main").textContent().contains("Passkeyregistratie vereist JavaScript"));
				assertTrue(page.locator("#passkey-password").isDisabled());
			}
		});
	}

	private void login(Page page) {
		var response = page.navigate(BASE + "/login");
		assertEquals(200, response.status());
		page.locator("#username").fill(username);
		page.locator("#password").fill(password);
		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Aanmelden").setExact(true)).click();
		page.waitForURL(BASE + "/dashboard");
	}

	private static String virtualDevice(CDPSession protocol, boolean automaticPresence) {
		var options = new JsonObject();
		options.addProperty("protocol", "ctap2");
		options.addProperty("transport", "internal");
		options.addProperty("hasResidentKey", true);
		options.addProperty("hasUserVerification", true);
		options.addProperty("isUserVerified", true);
		options.addProperty("automaticPresenceSimulation", automaticPresence);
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
		PasskeyRegistrationSettings fixturePasskeyRegistrationSettings() {
			return new PasskeyRegistrationSettings(true, BASE);
		}
	}
}
