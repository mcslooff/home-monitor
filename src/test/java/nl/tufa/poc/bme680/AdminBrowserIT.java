package nl.tufa.poc.bme680;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.web.context.support.StandardServletEnvironment;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.SameSiteAttribute;
import com.microsoft.playwright.options.Cookie;

import nl.tufa.poc.bme680.BrowserSmokeChecks.Step;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.IdentityConstraintProbeRepository;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.SpringDataHttpUserRepository;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.SpringDataMqttIdentityRepository;
import nl.tufa.poc.bme680.identity.application.UserAdministrationService;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
@ExtendWith(DatabaseFixtureExtension.class)
class AdminBrowserIT {
	private final String prefix = "browser" + UUID.randomUUID().toString().replace("-", "");
	private final String username = prefix + "admin";
	private final String password = UUID.randomUUID().toString();
	private final List<String> credentials = new ArrayList<>();
	private ConfigurableApplicationContext application;
	private DatabaseFixture database;
	private Playwright playwright;
	private Browser browser;
	private String base;

	@BeforeAll
	@Timeout(120)
	void start(DatabaseFixture fixture) {
		BrowserSmokeChecks.run(Step.SETUP, () -> {
			database = fixture;
			credentials.add(password);
			int mqttPort;
			try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
				mqttPort = socket.getLocalPort();
			}
			int port = mqttPort;
			var environment = new StandardServletEnvironment();
			// A developer's Spring/DB/MQTT environment or -D settings must never select a live configuration.
			environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
			environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
			application = new SpringApplicationBuilder(App.class).web(WebApplicationType.SERVLET)
					.environment(environment)
					.initializers(context -> TestPropertyValues.of(database.springProperties()).and(
							"server.address=127.0.0.1", "server.port=0",
							"mqtt.broker.host=127.0.0.1", "mqtt.broker.port=" + port,
							"mqtt.consumer.enabled=false", "mqtt.producer.enabled=false",
							"camel.component.paho.broker-url=tcp://127.0.0.1:" + port,
							"BOOTSTRAP_ADMIN_USERNAME=" + username, "BOOTSTRAP_ADMIN_PASSWORD=" + password)
							.applyTo(context))
					.run("--spring.config.location=classpath:/application.yml", "--spring.config.import=",
							"--spring.config.additional-location=");
			base = "http://127.0.0.1:" + ((ServletWebServerApplicationContext) application).getWebServer().getPort();
			// The CLI install is explicit. Never silently download, use a system browser or enable protocol logs.
			playwright = Playwright.create(new Playwright.CreateOptions().setEnv(Map.of(
					"PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1", "DEBUG", "", "PWDEBUG", "0")));
			browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
		});
	}

	@AfterAll
	@Timeout(90)
	void close() {
		BrowserSmokeChecks.run(Step.CLEANUP, () -> {
			try {
				if (playwright != null) {
					playwright.close();
				}
			} finally {
				try {
					if (application != null) {
						try {
							// Only this suite's generated data, also with an explicitly supplied test database.
							var probes = application.getBean(IdentityConstraintProbeRepository.class);
							probes.deleteGrants(prefix + "%");
							probes.deleteMqttReservations(prefix + "%");
							var mqtt = application.getBean(SpringDataMqttIdentityRepository.class);
							mqtt.findAll().stream().filter(identity -> identity.getUsername().startsWith(prefix))
									.forEach(identity -> mqtt.deleteById(identity.getId()));
							probes.deleteHttpReservations(prefix + "%");
							var users = application.getBean(SpringDataHttpUserRepository.class);
							users.findAll().stream().filter(user -> user.getUsername().startsWith(prefix))
									.forEach(user -> users.deleteById(user.getId()));
						} finally {
							application.close();
						}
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
	@Timeout(180)
	void testSharedDashboardLoginMigratesCookieAndLogsOutBothInterfacesWithAndWithoutJavascript() {
		BrowserSmokeChecks.run(Step.DASHBOARD, () -> {
			String name = prefix + "shared";
			String secret = UUID.randomUUID().toString();
			credentials.add(secret);
			application.getBean(UserAdministrationService.class).create(name, secret, true, Set.of(Role.USER, Role.ADMIN));
			for (boolean javascript : new boolean[]{true, false}) {
				try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript))) {
					context.addCookies(List.of(new Cookie("JSESSIONID", "test-legacy-session")
							.setDomain("127.0.0.1").setPath("/admin/ui").setHttpOnly(true).setSameSite(SameSiteAttribute.LAX)));
					var page = context.newPage();
					page.navigate(base + "/dashboard/login");
					heading(page, "Aanmelden op het dashboard").waitFor();
					assertTrue(context.cookies().stream().noneMatch(cookie ->
							cookie.name.equals("JSESSIONID") && cookie.path.equals("/admin/ui")),
							"Dashboard login must retire the old path-scoped cookie");
					page.locator("#username").fill(name);
					page.locator("#password").fill(secret);
					button(page, "Aanmelden").click();
					heading(page, "Meetdashboard").waitFor();
					var root = context.cookies().stream().filter(cookie -> cookie.name.equals("JSESSIONID")).findFirst().orElseThrow();
					assertTrue(root.path.equals("/") && root.httpOnly && root.sameSite == SameSiteAttribute.LAX,
							"Shared session cookie must have the reviewed attributes");
					String oldSession = root.value;
					var api = context.request().get(base + "/admin/users");
					try {
						assertEquals(401, api.status(), "Root cookie must not authenticate the Basic API");
					} finally {
						api.dispose();
					}
					link(page, "Beheer").click();
					heading(page, "Beheeroverzicht").waitFor();
					link(page, "Meetdashboard").click();
					heading(page, "Meetdashboard").waitFor();
					button(page, "Afmelden").click();
					heading(page, "Aanmelden op het dashboard").waitFor();
					page.navigate(base + "/admin/ui");
					heading(page, "Aanmelden").waitFor();
					assertTrue(page.url().endsWith("/admin/ui/login"), "Dashboard logout must also end administration login");
					assertTrue(context.cookies().stream().noneMatch(cookie ->
							cookie.name.equals("JSESSIONID") && cookie.value.equals(oldSession)),
							"Logout must not retain the old authenticated session");
				}
			}
		});
	}

	@Test
	@Timeout(180)
	void testAdminHttpHtmxAndMqttSecretHistoryFlow() {
		BrowserSmokeChecks.run(Step.HTTP_ACCOUNT, () -> {
			try (var context = browser.newContext()) {
				var page = context.newPage();
				var errors = new ArrayList<String>();
				page.onPageError(error -> errors.add("Browser page error"));
				login(page);
				assertTrue(context.cookies().stream().anyMatch(cookie -> "JSESSIONID".equals(cookie.name)
						&& cookie.httpOnly && "/".equals(cookie.path) && cookie.sameSite == SameSiteAttribute.LAX));
				var api = context.request().get(base + "/admin/users");
				try {
					assertEquals(401, api.status(), "Browser cookies must not authenticate the Basic API");
				} finally {
					api.dispose();
				}
				link(page, "Gebruikers en HTTP-clients beheren").click();
				link(page, "HTTP-account toevoegen").click();
				String name = prefix + "http";
				String accountPassword = UUID.randomUUID().toString();
				credentials.add(accountPassword);
				page.locator("#username").fill(name);
				page.locator("#role-SENSOR").check();
				password(page, accountPassword, accountPassword + "-different");
				credentials.add(accountPassword + "-different");
				var invalid = page.waitForResponse(response -> response.url().equals(base + "/admin/ui/users")
						&& response.request().method().equals("POST"), () -> button(page, "HTTP-account aanmaken").click());
				assertEquals(400, invalid.status());
				assertEquals("true", invalid.request().headerValue("HX-Request"));
				assertFalse(invalid.text().contains("<html"));
				assertNoCredentials(invalid.text());
				page.getByText("De twee wachtwoorden komen niet overeen.", new Page.GetByTextOptions().setExact(true)).waitFor();
				assertTrue(page.locator("#password").inputValue().isEmpty(), "Password must not be refilled");
				assertTrue(page.locator("#passwordConfirmation").inputValue().isEmpty(), "Password must not be refilled");
				page.waitForFunction("() => document.activeElement.id === 'content'");
				password(page, accountPassword, accountPassword);
				button(page, "HTTP-account aanmaken").click();
				heading(page, name).waitFor();
				String accountUrl = page.url().split("\\?")[0];
				assertTrue(page.locator(".role-list").innerText().contains("SENSOR"));
				link(page, "Rollen wijzigen…").click();
				page.locator("#role-SENSOR").uncheck();
				confirm(page);
				var roles = page.waitForResponse(response -> response.url().endsWith("/roles")
						&& response.request().method().equals("POST"), () -> button(page, "Rollen opslaan").click());
				assertEquals("true", roles.request().headerValue("HX-Request"));
				assertTrue(roles.headerValue("HX-Redirect").contains("?result=roles"));
				heading(page, name).waitFor();
				page.navigate(accountUrl + "/delete");
				page.locator("#confirmationName").fill(name);
				confirm(page);
				button(page, "Permanent verwijderen").click();
				heading(page, "Gebruikers en HTTP-clients").waitFor();
				secretFlow(page);
				logout(page);
				assertTrue(errors.isEmpty(), "Unexpected browser JavaScript error");
			}
		});
	}

	@Test
	@Timeout(180)
	void testOrdinaryFormsWithoutJavaScriptAndOneTimePostRefresh() {
		BrowserSmokeChecks.run(Step.FALLBACK, () -> {
			try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(false))) {
				var page = context.newPage();
				login(page);
				link(page, "Gebruikers en HTTP-clients beheren").click();
				link(page, "HTTP-account toevoegen").click();
				String name = prefix + "ordinary";
				String accountPassword = UUID.randomUUID().toString();
				credentials.add(accountPassword);
				page.locator("#username").fill(name);
				password(page, accountPassword, accountPassword);
				button(page, "HTTP-account aanmaken").click();
				heading(page, name).waitFor();
				link(page, "HTTP-account permanent verwijderen…").click();
				page.locator("#confirmationName").fill(name);
				confirm(page);
				button(page, "Permanent verwijderen").click();
				heading(page, "Gebruikers en HTTP-clients").waitFor();
				var creates = countPosts(page, "/admin/ui/mqtt-identities/devices");
				createDevice(page, prefix + "plain");
				String secret = issuedSecret(page);
				var response = page.reload();
				// Chromium may resubmit the POST without JavaScript; the server must refuse a second execution.
				assertEquals(409, response.status());
				assertTrue(page.locator("#issued-secret").count() == 0, "One-time secret must not return");
				assertFalse(page.content().contains(secret), "One-time secret must not return");
				assertEquals(2, creates.get(), "Only the original POST and the refused explicit refresh");
				logout(page);
			}
		});
	}

	private void secretFlow(Page page) {
		BrowserSmokeChecks.run(Step.MQTT_CREATE, () -> {
			var creates = countPosts(page, "/admin/ui/mqtt-identities/devices");
			var rotations = new AtomicInteger();
			page.onRequest(request -> {
				if (request.method().equals("POST") && request.url().endsWith("/credentials")) {
					rotations.incrementAndGet();
				}
			});
			createDevice(page, prefix + "js");
			String first = issuedSecret(page);
			page.waitForFunction("() => location.pathname.match(/mqtt-identities\\/[0-9]+$/)");
			String detail = page.url();
			BrowserSmokeChecks.run(Step.HISTORY, () -> {
				// Leaving then going back exercises a real cached-document/history restore, not a crafted POST.
				page.navigate(base + "/admin/ui");
				page.goBack();
				heading(page, "Accountgegevens").waitFor();
				assertSecretAbsent(page, first);
				var refresh = page.reload();
				assertEquals("GET", refresh.request().method());
				assertSecretAbsent(page, first);
				assertEquals(1, creates.get());
			});
			page.navigate(detail);
			link(page, "Verbindingsgeheim vervangen…").click();
			confirm(page);
			var issued = page.waitForResponse(response -> response.url().endsWith("/credentials")
					&& response.request().method().equals("POST"), () -> button(page, "Vervangen en nieuw geheim tonen").click());
			assertEquals(200, issued.status());
			assertTrue(issued.headerValue("Cache-Control").contains("no-store"));
			assertTrue(issued.request().headerValue("HX-Request") == null, "Credential issuance must be an ordinary POST");
			String second = issuedSecret(page);
			assertFalse(first.equals(second), "Rotation must replace the secret");
			link(page, "Geheimweergave verlaten en account bekijken").click();
			page.goBack();
			heading(page, "Accountgegevens").waitFor();
			assertSecretAbsent(page, first);
			assertSecretAbsent(page, second);
			page.reload();
			assertSecretAbsent(page, second);
			assertEquals(1, rotations.get(), "History/refresh must not rotate twice");
			// HTMX 2.0.8 keeps a path marker even with its HTML history cache disabled.
			assertTrue((Boolean) page.evaluate("""
					() => localStorage.length === 0 &&
					  Object.keys(sessionStorage).every(key => key === 'htmx-current-path-for-history') &&
					  (sessionStorage.getItem('htmx-current-path-for-history') || '/admin/ui').startsWith('/admin/ui')
					"""), "Only non-secret HTMX path metadata may remain; no cached HTML snapshots");
			assertNoCredentials((String) page.evaluate(
					"() => JSON.stringify([Object.entries(localStorage), Object.entries(sessionStorage)])"));
		});
	}

	private void createDevice(Page page, String name) {
		page.navigate(base + "/admin/ui/mqtt-identities/new-device");
		page.locator("#username").fill(name);
		page.locator("#deviceId").fill(name);
		button(page, "Verder naar controleren").click();
		heading(page, "Account controleren").waitFor();
		page.locator("input[name=confirmed]").check();
		var issuance = page.waitForResponse(response -> response.url().endsWith("/devices")
				&& response.request().method().equals("POST"), () -> button(page, "Account aanmaken en geheim tonen").click());
		assertEquals(200, issuance.status());
		assertTrue(issuance.headerValue("Cache-Control").contains("no-store"));
		assertTrue(issuance.request().headerValue("HX-Request") == null);
		heading(page, "Verbindingsgeheim opslaan").waitFor();
	}

	private String issuedSecret(Page page) {
		heading(page, "Verbindingsgeheim opslaan").waitFor();
		String secret = page.locator("#issued-secret").inputValue();
		credentials.add(secret);
		assertTrue(secret.length() == 43, "Expected a generated one-time secret");
		return secret;
	}

	private void login(Page page) {
		BrowserSmokeChecks.run(Step.LOGIN, () -> {
			page.setDefaultTimeout(15_000);
			page.setDefaultNavigationTimeout(30_000);
			var login = page.navigate(base + "/admin/ui/login");
			assertTrue(login.headerValue("Cache-Control").contains("no-store"));
			page.locator("#username").fill(username);
			page.locator("#password").fill(password);
			button(page, "Aanmelden").click();
			heading(page, "Beheeroverzicht").waitFor();
		});
	}

	private void logout(Page page) {
		BrowserSmokeChecks.run(Step.LOGOUT, () -> {
			// A refused POST refresh is an error page without navigation; navigate to an ordinary protected GET first.
			page.navigate(base + "/admin/ui");
			button(page, "Afmelden").click();
			heading(page, "Aanmelden").waitFor();
			page.goBack();
			heading(page, "Aanmelden").waitFor();
			page.reload();
			heading(page, "Aanmelden").waitFor();
			assertNoCredentials(page.content());
		});
	}

	private void assertNoCredentials(String html) {
		for (String credential : credentials) {
			assertFalse(html.contains(credential), "Credential material must not appear in this response");
		}
		assertFalse(html.contains("{bcrypt}"), "Hashes must not appear in browser responses");
	}

	private void assertSecretAbsent(Page page, String secret) {
		assertTrue(page.locator("#issued-secret").count() == 0, "One-time secret must not return");
		assertFalse(page.content().contains(secret), "One-time secret must not return");
	}

	private static AtomicInteger countPosts(Page page, String path) {
		var count = new AtomicInteger();
		page.onRequest(request -> {
			if (request.method().equals("POST") && request.url().endsWith(path)) {
				count.incrementAndGet();
			}
		});
		return count;
	}

	private static void password(Page page, String password, String repeated) {
		page.locator("#password").fill(password);
		page.locator("#passwordConfirmation").fill(repeated);
		confirm(page);
	}

	private static void confirm(Page page) {
		page.locator("input[name=confirmed]").check();
	}

	private static Locator link(Page page, String name) {
		return page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName(name).setExact(true));
	}

	private static Locator button(Page page, String name) {
		return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(name).setExact(true));
	}

	private static Locator heading(Page page, String name) {
		return page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName(name).setExact(true));
	}
}
