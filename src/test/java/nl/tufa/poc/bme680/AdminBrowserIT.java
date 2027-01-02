package nl.tufa.poc.bme680;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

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
import com.microsoft.playwright.Route;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.SameSiteAttribute;
import com.microsoft.playwright.options.Cookie;

import nl.tufa.poc.bme680.BrowserSmokeChecks.Step;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.IdentityConstraintProbeRepository;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.SpringDataHttpUserRepository;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.SpringDataMqttIdentityRepository;
import nl.tufa.poc.bme680.identity.application.UserAdministrationService;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository;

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
							"remeha.key-file=",
							"remeha.collection.enabled=false",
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
							application.getBean(nl.tufa.poc.bme680.measurement.infrastructure.persistence.MeasurementConstraintProbeRepository.class)
									.deleteOwnedMeasurements(prefix + "%");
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
	@Timeout(120)
	void testRemehaFormUsesPrgAndScrubsSensitiveFieldsWithoutCloudAuthentication() {
		BrowserSmokeChecks.run(Step.LOGIN, () -> {
			String account = "browser-fixture@example.invalid";
			String secret = "browser-remote-fixture-password";
			credentials.add(secret);
			for (boolean javascript : new boolean[]{true, false}) {
				try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
						var coverage = BrowserJavascriptCoverage.capture(context)) {
					var page = context.newPage();
					login(page);
					link(page, "Remeha instellen").click();
					heading(page, "Remeha instellen").waitFor();
					assertRenderedTitlesAndLabels(page);
					assertEquals("", page.locator("#remeha-account").inputValue());
					assertEquals("", page.locator("#remeha-password").inputValue());
					assertNull(page.locator("#remeha-settings").getAttribute("open"));
					assertRemehaAdminLayout(page, "first-setup", javascript);
					page.locator("#remeha-settings > summary").focus();
					page.keyboard().press("Enter");
					assertTrue(page.locator("#remeha-dashboard-minutes").isVisible());
					assertTrue(page.locator("#remeha-daily-history").isVisible());
					page.locator("#remeha-settings > summary").press("Enter");
					if (javascript) {
						page.locator("#remeha-account").fill(account);
						page.locator("#remeha-password").fill(secret);
						assertEquals(secret, page.evaluate(
								"new FormData(document.querySelector('form[data-sensitive-form]')).get('password')"));
						assertEquals(account, page.locator("#remeha-account").inputValue());
						assertEquals("", page.locator("#remeha-password").inputValue());
						page.locator("#remeha-account").fill(account);
						page.locator("#remeha-password").fill(secret);
						page.navigate(base + "/admin/ui");
						page.goBack();
						heading(page, "Remeha instellen").waitFor();
						assertEquals("", page.locator("#remeha-account").inputValue());
						assertEquals("", page.locator("#remeha-password").inputValue());
					}
					page.locator("#remeha-account").fill(account);
					page.locator("#remeha-password").fill(secret);
					button(page, "Account koppelen").click();
					page.waitForURL("**/admin/ui/remeha?result=KEY");
					assertTrue(page.locator("#remeha-feedback").textContent().contains("encryptiesleutel"));
					assertEquals(account, page.locator("#remeha-account").inputValue());
					assertEquals("", page.locator("#remeha-password").inputValue());
					assertNoCredentials(page.content());
					page.reload();
					assertEquals(account, page.locator("#remeha-account").inputValue());
					assertEquals("", page.locator("#remeha-password").inputValue());
					if (javascript) {
						assertFalse(page.evaluate("JSON.stringify(Object.entries(localStorage))").toString().contains(secret));
						assertFalse(page.evaluate("JSON.stringify(Object.entries(localStorage))").toString().contains(account));
					}
					assertNull(application.getBean(nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthStore.class)
							.read().sealedSecret());
					assertRemehaMaintenanceStates(page, javascript);
					logout(page);
					login(page);
					page.navigate(base + "/admin/ui/remeha");
					assertEquals("", page.locator("#remeha-account").inputValue());
				}
			}
		});
	}

	private void assertRemehaMaintenanceStates(Page page, boolean javascript) throws Exception {
		assertTrue(database.isDisposable());
		assertFalse(application.getBean(nl.tufa.poc.bme680.remeha.application.RemehaCollector.class).available());
		var jdbc = new org.springframework.jdbc.core.JdbcTemplate(database.dataSource());
		String[] fields = {"revision", "sealed_secret", "enabled", "authentication_blocked", "next_attempt_ms",
				"validated_at_ms", "lease_owner", "lease_until_ms", "failures", "last_failure"};
		var before = jdbc.queryForMap("SELECT " + String.join(",", fields) + " FROM remeha_authentication WHERE id=1");
		try {
			// Presentation fixtures only: worker disabled, no cloud login or secret decryption.
			jdbc.update("""
					UPDATE remeha_authentication SET revision=revision+1,sealed_secret='synthetic-browser-state',
					enabled=TRUE,authentication_blocked=FALSE,next_attempt_ms=0,lease_owner=NULL,lease_until_ms=0 WHERE id=1
					""");
			page.navigate(base + "/admin/ui/remeha");
			heading(page, "Uitlezen ingeschakeld").waitFor();
			assertNull(page.locator("#remeha-account-maintenance").getAttribute("open"));
			assertFalse(page.locator("#remeha-password").isVisible());
			assertTrue(button(page, "Uitlezen uitschakelen").isVisible());
			assertRemehaAdminLayout(page, "consent-enabled", javascript);
			page.locator("#remeha-account-maintenance > summary").focus();
			page.keyboard().press("Enter");
			assertTrue(page.locator("#remeha-password").isVisible());
			assertTrue(page.locator("#remeha-replacement-warning").innerText().contains("gaat uitlezen uit"));
			assertEquals("", page.locator("#remeha-password").inputValue());
			jdbc.update("UPDATE remeha_authentication SET enabled=FALSE,revision=revision+1 WHERE id=1");
			page.reload();
			heading(page, "Klaar voor uitlezen").waitFor();
			assertTrue(button(page, "Uitlezen inschakelen").isVisible());
			jdbc.update("""
					UPDATE remeha_authentication SET authentication_blocked=TRUE,next_attempt_ms=?,revision=revision+1 WHERE id=1
					""", Instant.now().plusSeconds(120).toEpochMilli());
			page.reload();
			heading(page, "Opnieuw aanmelden nodig").waitFor();
			assertTrue(page.locator("#remeha-account-maintenance").getAttribute("open") != null);
			assertTrue(button(page, "Opnieuw aanmelden en opslaan").isDisabled());
			assertTrue(page.content().contains("Uit- en inschakelen"));
			assertRemehaAdminLayout(page, "blocked", javascript);
			jdbc.update("""
					UPDATE remeha_authentication SET lease_owner='synthetic-browser-state',lease_until_ms=?,revision=revision+1 WHERE id=1
					""", Instant.now().plusSeconds(120).toEpochMilli());
			page.reload();
			heading(page, "Aanmelden of vernieuwen bezig").waitFor();
			assertTrue(button(page, "Uitlezen uitschakelen").isVisible());
			assertFalse(button(page, "Uitlezen uitschakelen").isDisabled());
			assertRemehaAdminLayout(page, "busy-consent-off", javascript);
		} finally {
			String assignments = java.util.Arrays.stream(fields).map(field -> field + "=?")
					.collect(java.util.stream.Collectors.joining(","));
			jdbc.update("UPDATE remeha_authentication SET " + assignments + " WHERE id=1",
					java.util.Arrays.stream(fields).map(before::get).toArray());
		}
	}

	private void assertRemehaAdminLayout(Page page, String state, boolean javascript) throws Exception {
		var directory = java.nio.file.Path.of("target/ui-review/remeha168");
		java.nio.file.Files.createDirectories(directory);
		for (int width : new int[]{1440, 390, 320}) {
			page.setViewportSize(width, 900);
			assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= innerWidth"));
			assertRenderedTitlesAndLabels(page);
			page.screenshot(new Page.ScreenshotOptions().setFullPage(true).setPath(
					directory.resolve(state + "-" + width + (javascript ? "-js.png" : "-nojs.png"))));
		}
	}

	@Test
	@Timeout(180)
	void testOneLoginAndStableRoleBasedNavigationFromBothOldEntrancesWithoutJavascriptDependency() {
		BrowserSmokeChecks.run(Step.LOGIN, () -> {
			var roles = List.of(Set.of(Role.USER), Set.of(Role.ADMIN), Set.of(Role.USER, Role.ADMIN));
			var entries = List.of("/admin/ui/login", "/dashboard/login", "/login");
			for (int index = 0; index < roles.size(); index++) {
				String name = prefix + "oneentry" + index;
				String secret = UUID.randomUUID().toString();
				credentials.add(secret);
				application.getBean(UserAdministrationService.class).create(name, secret, true, roles.get(index));
				boolean reader = roles.get(index).contains(Role.USER);
				boolean manager = roles.get(index).contains(Role.ADMIN);
				var expected = reader ? (manager ? List.of("Home", "KNMI", "Remeha", "Verwarmingsanalyse", "Beheer", "Mijn passkeys")
						: List.of("Home", "KNMI", "Remeha", "Verwarmingsanalyse", "Mijn passkeys")) : List.of("Beheer", "Mijn passkeys");
				for (boolean javascript : new boolean[]{true, false}) {
					try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
							var coverage = BrowserJavascriptCoverage.capture(context)) {
						var page = context.newPage();
						page.navigate(base + entries.get(index));
						heading(page, "Aanmelden").waitFor();
						assertRenderedTitlesAndLabels(page);
						assertNull(page.locator("#username").getAttribute("autofocus"));
						page.locator("#username").fill(name);
						page.locator("#password").fill(secret);
						button(page, "Aanmelden").click();
						heading(page, reader ? "Dashboard" : "Beheeroverzicht").waitFor();
						openMenu(page);
						var navigation = page.getByRole(AriaRole.NAVIGATION,
								new Page.GetByRoleOptions().setName("Hoofdnavigatie").setExact(true));
						assertEquals(expected, navigation.locator(":scope > a").allTextContents());
						if (reader && manager) {
							link(page, "Beheer").click();
							heading(page, "Beheeroverzicht").waitFor();
							openMenu(page);
							assertEquals(expected, navigation.locator(":scope > a").allTextContents());
							assertEquals(1, page.locator("nav[aria-label='Beheer']").count());
							link(page, "Home").click();
							heading(page, "Dashboard").waitFor();
							openMenu(page);
							assertEquals(expected, navigation.locator(":scope > a").allTextContents());
							page.navigate(base + "/dashboard/weather");
							openMenu(page);
							assertEquals("page", navigation.locator(":scope > a[href='/dashboard/weather']").getAttribute("aria-current"));
							assertEquals(0, navigation.locator("a[href='/dashboard'][aria-current]").count());
						}
						page.setViewportSize(390, 844);
						assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"));
						button(page, "Afmelden").click();
						heading(page, "Aanmelden").waitFor();
						assertTrue(page.url().endsWith("/login"));
					}
				}
			}
		});
	}

	@Test
	@Timeout(180)
	void testSidebarDefaultsToClosedRemembersTabChoiceAndIncludesRegisteredAndHttpSensors() {
		BrowserSmokeChecks.run(Step.LOGIN, () -> {
			String viewer = prefix + "sidebarviewer";
			String secret = UUID.randomUUID().toString();
			credentials.add(secret);
			application.getBean(UserAdministrationService.class).create(viewer, secret, true, Set.of(Role.USER, Role.ADMIN));
			var mqtt = application.getBean(nl.tufa.poc.bme680.identity.application.MqttAdministrationService.class);
			String empty = prefix + "sidebarempty";
			String both = prefix + "sidebarboth";
			String http = prefix + "sidebarhttp";
			mqtt.createDevice(empty, empty);
			mqtt.createDevice(both, both);
			mqtt.createService(prefix + "sidebarsvc");
			var now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
			var measurements = application.getBean(MeasurementRepository.class);
			measurements.store(browserReading(both, "Oud_label", now.minusSeconds(60), now));
			measurements.store(browserReading(both, "Actueel_label", now, now));
			measurements.store(browserReading(http, "HTTP_sensor", now, now));
			for (boolean javascript : List.of(true, false)) {
				try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
						var coverage = BrowserJavascriptCoverage.capture(context)) {
					var page = context.newPage();
					page.navigate(base + "/login");
					page.locator("#username").fill(viewer);
					page.locator("#password").fill(secret);
					button(page, "Aanmelden").click();
					heading(page, "Dashboard").waitFor();
					assertNull(page.locator("#app-menu").getAttribute("open"));
					var screenshots = java.nio.file.Path.of("target/ui-review/sidebar190");
					java.nio.file.Files.createDirectories(screenshots);
					for (int width : new int[]{1440, 390, 320}) {
						page.setViewportSize(width, 900);
						var summary = page.locator("#app-menu > summary");
						summary.focus();
						page.keyboard().press("Enter");
						assertTrue(page.locator("#app-menu").getAttribute("open") != null);
						assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= innerWidth"));
						assertEquals(1, page.locator("#app-menu a[href='/dashboard/sources/" + both + "']").count());
						assertEquals("Actueel_label · " + both,
								page.locator("#app-menu a[href='/dashboard/sources/" + both + "']").textContent());
						assertEquals(1, page.locator("#app-menu a[href='/dashboard/sources/" + http + "']").count());
						assertFalse(page.locator("#app-menu").textContent().contains(prefix + "sidebarsvc"));
						page.screenshot(new Page.ScreenshotOptions().setFullPage(true).setPath(
								screenshots.resolve(width + (javascript ? "-js.png" : "-nojs.png"))));
						summary.click();
						assertNull(page.locator("#app-menu").getAttribute("open"));
					}
					openMenu(page);
					page.locator("#app-menu a[href='/dashboard/sources/" + empty + "']").click();
					heading(page, "Meetdashboard").waitFor();
					assertTrue(page.locator("main").textContent().contains("Deze sensor heeft nog geen opgeslagen metingen."));
					if (javascript) assertTrue(page.locator("#app-menu").getAttribute("open") != null);
					else assertNull(page.locator("#app-menu").getAttribute("open"));
					openMenu(page);
					page.locator("#app-menu a[href='/dashboard/sensors/history']").click();
					heading(page, "Sensorgrafieken").waitFor();
					assertEquals(0, page.locator("main a[href='/dashboard/sources/" + empty + "/history']").count());
					assertTrue(page.locator("main").textContent().contains(empty + " · Nog geen metingen"));
					page.locator("main a[href='/dashboard/sources/" + http + "/history']").click();
					heading(page, "Historische meetgegevens").waitFor();
					openMenu(page);
					page.locator("#app-menu a[href='/dashboard/remeha/history']").click();
					heading(page, "Remeha numerieke historie").waitFor();
					openMenu(page);
					if (javascript) {
						page.locator("#app-menu > summary").focus();
						page.keyboard().press("Escape");
						assertNull(page.locator("#app-menu").getAttribute("open"));
						assertEquals(true, page.locator("#app-menu > summary").evaluate("node => document.activeElement === node"));
					}
					button(page, "Afmelden").click();
					heading(page, "Aanmelden").waitFor();
				}
			}
		});
	}

	@Test
	@Timeout(120)
	void testStoredRemehaReadingsHistoryAndEnergyWorkWithAndWithoutJavascript() {
		BrowserSmokeChecks.run(Step.LOGIN, () -> {
			String name = prefix + "remehareader";
			String password = UUID.randomUUID().toString();
			credentials.add(password);
			application.getBean(UserAdministrationService.class).create(name, password, true, Set.of(Role.USER));
			var source = application.getBean(nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore.class).status().sourceId();
			String fixture = """
					{"appliances":[{"applianceId":"browser-fixture","houseName":"Browser Remeha fixture",
					"waterPressure":1.75,"applianceOnline":false,"operatingMode":"heating",
					"climateZones":[{"climateZoneId":"living","applianceId":"browser-fixture","name":"Woonkamer",
					  "roomTemperature":21.4,"setPoint":22,"activeComfortDemand":"heating"},
					 {"climateZoneId":"bedroom","applianceId":"browser-fixture","name":"Slaapkamer","setPoint":18}],
					"hotWaterZones":[{"hotWaterZoneId":"water","applianceId":"browser-fixture","name":"Boiler",
					  "dhwTemperature":null,"targetSetpoint":60}]}]}
					""";
			var reader = new nl.tufa.poc.bme680.remeha.infrastructure.api.RemehaResponseReader();
			var snapshotStore = application.getBean(nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotRepository.class);
			var sampledAt = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).minusSeconds(60);
			for (int i = 23; i >= 0; i--) {
				String json = fixture.replace("\"waterPressure\":1.75", "\"waterPressure\":" + (i == 9 ? "null" : i == 21 ? "4.5" : "1.75"))
						.replace("\"setPoint\":18", "\"setPoint\":" + (i == 21 ? "23" : "18"));
				var at = sampledAt.minusSeconds(i * 600L + (i >= 12 ? 2400 : 0));
				snapshotStore.store(new nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot(source,
						reader.dashboard(json.getBytes(java.nio.charset.StandardCharsets.UTF_8), at)));
			}
			for (boolean javascript : new boolean[]{true, false}) {
				try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
						var coverage = BrowserJavascriptCoverage.capture(context)) {
					var page = context.newPage();
					page.navigate(base + "/login");
					page.locator("#username").fill(name);
					page.locator("#password").fill(password);
					button(page, "Aanmelden").click();
					heading(page, "Dashboard").waitFor();
					link(page, "Remeha").click();
					heading(page, "Remeha — opgeslagen gegevens").waitFor();
					assertEquals(2, page.locator(".remeha-zone").filter(new Locator.FilterOptions().setHasText("Klimaatzone")).count());
					assertNull(page.locator("#remeha-data-details").getAttribute("open"));
					assertRemehaLayout(page, "overview", javascript);
					page.locator("#remeha-data-details > summary").click();
					assertTrue(page.locator("#remeha-collection-state").isVisible());
					page.locator("#remeha-data-details > summary").click();
					link(page, "Browser Remeha fixture").click();
					heading(page, "Browser Remeha fixture").waitFor();
					assertTrue(page.content().contains("Offline (volgens provider)"));
					assertTrue(page.content().contains("1.75"));
					assertEquals(1, page.locator(".remeha-key-values").getByRole(AriaRole.LINK,
							new Locator.GetByRoleOptions().setName("Waterdruk").setExact(false)).count());
					assertRemehaLayout(page, "detail", javascript);
					page.locator(".remeha-key-values a").filter(new Locator.FilterOptions().setHasText("Waterdruk")).click();
					heading(page, "Remeha — numerieke historie").waitFor();
					assertEquals(20, page.locator("#remeha-history-table tbody tr").count());
					assertEquals(23, page.locator("svg.history-chart circle").count());
					assertRenderedTitlesAndLabels(page);
					assertKeyboardChartScroll(page);
					page.locator("#remeha-overview-points summary").click();
					assertTrue(page.locator("#remeha-overview-table").isVisible());
					assertEquals(24, page.locator("#remeha-overview-table tbody tr").count());
					page.locator("#remeha-overview-points summary").click();
					String bedroom = "SET_POINT:" + nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingKey.of("bedroom");
					page.locator("#remeha-metric").selectOption(bedroom);
					button(page, "Laatste 7 dagen").click();
					assertTrue(page.content().contains("Klimaatzone · Slaapkamer"));
					assertEquals(bedroom, page.locator("#remeha-metric").inputValue());
					var localTime = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME.withZone(java.time.ZoneId.of("Europe/Amsterdam"));
					page.locator("#remeha-history-from").fill(localTime.format(sampledAt.minusSeconds(6 * 3600)));
					page.locator("#remeha-history-to").fill(localTime.format(sampledAt.plusSeconds(60)));
					button(page, "Gekozen datums tonen").click();
					assertRemehaLayout(page, "history", javascript);
					page.locator("#remeha-history-from").fill("2026-03-29T02:30");
					page.locator("#remeha-history-to").fill("2026-03-30T00:00");
					button(page, "Gekozen datums tonen").click();
					page.locator("#remeha-filter-errors").waitFor();
					assertTrue(page.locator("#remeha-error-from").innerText().contains("bestaat niet"));
					assertEquals(bedroom, page.locator("#remeha-metric").inputValue());
					button(page, "Laatste 24 uur").focus();
					page.keyboard().press("Enter");
					page.locator("#remeha-history-table").waitFor();
					assertEquals(0, page.locator("#remeha-filter-errors").count());
					String historyRoute = page.url().split("\\?", 2)[0];
					page.navigate(historyRoute + "?from=2026-10-25T00:30:00.123456789Z&to=2026-10-25T01:30:00.123456789Z");
					assertEquals("text", page.locator("#remeha-history-from").getAttribute("type"));
					assertEquals("2026-10-25T02:30:00.123456789", page.locator("#remeha-history-from").inputValue());
					button(page, "Gekozen datums tonen").click();
					page.locator("#remeha-history-table").waitFor();
					assertEquals("2026-10-25T02:30:00.123456789", page.locator("#remeha-history-from").inputValue());
					assertEquals("+02:00", page.locator("#remeha-history-from-offset").inputValue());
					assertEquals("+01:00", page.locator("#remeha-history-to-offset").inputValue());
					link(page, "Browser Remeha fixture").click();
					link(page, "Energieperioden").click();
					heading(page, "Remeha — energieperioden").waitFor();
					assertTrue(page.content().contains("Geen opgeslagen perioden"));
					assertEquals(0, page.locator("#remeha-energy-table tbody tr").count());
					page.locator("#remeha-granularity").selectOption("YEARLY");
					button(page, "Gekozen datums tonen").click();
					button(page, "Laatste 730 dagen").click();
					String originalFrom = page.locator("#remeha-energy-from").inputValue();
					page.locator("#remeha-granularity").selectOption("DAILY");
					button(page, "Gekozen datums tonen").click();
					page.locator("#remeha-filter-errors").waitFor();
					assertEquals(originalFrom, page.locator("#remeha-energy-from").inputValue());
					assertTrue(page.locator("#remeha-error-to").innerText().contains("7 dagen"));
					assertRemehaLayout(page, "energy-error", javascript);
					button(page, "Laatste 7 dagen").click();
					page.locator("#remeha-energy-table").waitFor();
					assertEquals("DAILY", page.locator("#remeha-granularity").inputValue());
					String returnTarget = page.url();
					button(page, "Afmelden").click();
					page.navigate(returnTarget);
					heading(page, "Aanmelden").waitFor();
					page.locator("#username").fill(name);
					page.locator("#password").fill(password);
					button(page, "Aanmelden").click();
					heading(page, "Remeha — energieperioden").waitFor();
					assertTrue(page.url().contains("range=7d"));
					assertEquals("DAILY", page.locator("#remeha-granularity").inputValue());
					assertNoCredentials(page.content());
				}
			}
		});
	}

	private void assertRemehaLayout(Page page, String screen, boolean javascript) throws Exception {
		var directory = java.nio.file.Path.of("target/ui-review",
				screen.equals("overview") || screen.equals("detail") ? "remeha165"
						: screen.equals("history") ? "remeha167" : "remeha166");
		java.nio.file.Files.createDirectories(directory);
		for (int width : new int[]{1440, 390, 320}) {
			page.setViewportSize(width, 900);
			assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= innerWidth"));
			assertEquals(true, page.evaluate("""
					[...document.querySelectorAll('.remeha-key-values .reading-number')].every(value =>
					  value.getBoundingClientRect().height <= parseFloat(getComputedStyle(value).lineHeight) + 1)
					"""), "Fixture values, status words and units fit on one line");
			page.screenshot(new Page.ScreenshotOptions().setFullPage(true).setPath(
					directory.resolve(screen + "-" + width + (javascript ? "-js.png" : "-nojs.png"))));
		}
	}

	@Test
	@Timeout(120)
	void testSharedLoginReturnsToHistoricalSelectionAfterSessionRevisionChanges() {
		BrowserSmokeChecks.run(Step.HISTORY, () -> {
			String name = prefix + "returnviewer";
			String secret = UUID.randomUUID().toString();
			credentials.add(secret);
			var service = application.getBean(UserAdministrationService.class);
			var account = service.create(name, secret, true, Set.of(Role.USER));
			String source = prefix + "returnsource";
			var now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
			application.getBean(MeasurementRepository.class).store(browserReading(source, "Return_fixture", now, now));
			String target = base + "/dashboard/sources/" + source + "/history?metric=humidity&range=24h";
			try (var context = browser.newContext(); var coverage = BrowserJavascriptCoverage.capture(context)) {
				var page = context.newPage();
				for (int login = 0; login < 2; login++) {
					page.navigate(target);
					heading(page, "Aanmelden").waitFor();
					assertEquals(login == 0 ? 0 : 1,
							page.locator(".notice").filter(new Locator.FilterOptions().setHasText("Je aanmelding is niet meer geldig")).count());
					page.locator("#username").fill(name);
					page.locator("#password").fill(secret);
					button(page, "Aanmelden").click();
					heading(page, "Historische meetgegevens").waitFor();
					assertTrue(page.url().contains("/history?metric=humidity&from="));
					assertFalse(page.url().contains("range="));
					assertEquals("humidity", page.locator("#history-metric").inputValue());
					if (login == 0) {
						target = page.url();
						long actor = application.getBean(nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository.class)
								.findByUsername(username).orElseThrow().id();
						service.setEnabled(actor, account.id(), false);
						service.setEnabled(actor, account.id(), true);
					}
				}
				button(page, "Afmelden").click();
				heading(page, "Aanmelden").waitFor();
				assertEquals(0, page.locator(".notice").filter(
						new Locator.FilterOptions().setHasText("Je aanmelding is niet meer geldig")).count());
			}
		});
	}

	@Test
	@Timeout(90)
	void testCompactLoginRetainsOnlyUsernameAndOffersAccessiblePasswordHelp() {
		BrowserSmokeChecks.run(Step.LOGIN, () -> {
			for (boolean javascript : new boolean[]{true, false}) {
				try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
						var coverage = BrowserJavascriptCoverage.capture(context)) {
					var page = context.newPage();
					page.navigate(base + "/login");
					page.locator("#username").fill(username);
					page.locator("#password").fill("disposable-wrong-password");
					if (javascript) {
						button(page, "Toon wachtwoord").click();
						assertEquals("text", page.locator("#password").getAttribute("type"));
						assertEquals("true", page.locator("#login-password-toggle").getAttribute("aria-pressed"));
						button(page, "Verberg wachtwoord").click();
						assertEquals("password", page.locator("#password").getAttribute("type"));
					}
					button(page, "Aanmelden").click();
					page.locator("#login-error").waitFor();
					assertEquals(username, page.locator("#username").inputValue());
					assertEquals("", page.locator("#password").inputValue());
					assertFalse(page.url().contains(username));
					if (javascript) {
						assertEquals("login-error", page.evaluate("document.activeElement.id"));
					}
					for (int width : new int[]{320, 390, 1440}) {
						page.setViewportSize(width, 844);
						assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= innerWidth"));
					}
					page.locator(".login-help summary").click();
					assertTrue(page.locator(".login-help").textContent().contains("installatiebeheerder"));
					page.reload();
					assertEquals("", page.locator("#username").inputValue());
					page.locator("#username").fill(username);
					page.locator("#password").fill(password);
					button(page, "Aanmelden").click();
					heading(page, "Beheeroverzicht").waitFor();
					logout(page);
					assertEquals("", page.locator("#username").inputValue());
				}
			}
		});
	}

	@Test
	@Timeout(120)
	void testWeatherStorageOnlyPagesAndHistoryWorkWithAndWithoutJavascript() {
		BrowserSmokeChecks.run(Step.DASHBOARD, () -> {
			String name = prefix + "weatheruser";
			String secret = UUID.randomUUID().toString();
			credentials.add(secret);
			application.getBean(UserAdministrationService.class).create(name, secret, true, Set.of(Role.USER));
			var repository = application.getBean(nl.tufa.poc.bme680.weather.domain.port.WeatherRepository.class);
			Instant time = Instant.ofEpochSecond(Math.floorDiv(Instant.now().getEpochSecond(), 600) * 600).minusSeconds(3600);
			var jdbc = new org.springframework.jdbc.core.JdbcTemplate(database.dataSource());
			try {
				repository.store(nl.tufa.poc.bme680.dashboard.WeatherFixtures.row(time).observation());
				repository.store(nl.tufa.poc.bme680.dashboard.WeatherFixtures.row(time.plusSeconds(1200)).observation());
				for (boolean javascript : new boolean[]{true, false}) {
					try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
							var coverage = BrowserJavascriptCoverage.capture(context)) {
						var page = context.newPage();
						var external = new ArrayList<String>();
						page.onRequest(request -> {
							if (!request.url().startsWith(base + "/")) {
								external.add("external");
							}
						});
						page.navigate(base + "/dashboard/login");
						page.locator("#username").fill(name);
						page.locator("#password").fill(secret);
						button(page, "Aanmelden").click();
						heading(page, "Dashboard").waitFor();
						assertEquals(1, page.locator("[aria-label='Afzonderlijke KNMI-bron']").count());
						assertFalse(page.content().contains("Geen lokale sensormeting of gebiedsgemiddelde"));
						assertFalse(page.content().contains("verbindingsstatus of kwaliteitskeurmerk"));
						link(page, "KNMI").click();
						heading(page, "KNMI-waarnemingen").waitFor();
						assertEquals(16, page.locator("[data-weather-field]").count());
						assertTrue(page.content().contains("Import uitgeschakeld"));
						assertTrue(page.content().contains("Verouderde waarneming"));
						assertTrue(page.content().contains("21.12 °C"));
						assertTrue(page.locator("[data-weather-field=dd]").innerText().contains("0 °"));
						assertFalse(page.locator("[data-weather-field=dd]").innerText().contains("onbevestigd"));
						assertFalse(page.content().contains("Bron en beperkingen"));
						assertFalse(page.content().contains("niet handmatig gevalideerd"));
						assertFalse(page.content().contains("KNMI-endorsement"));
						assertFalse(page.content().contains("Overlappende waarden niet optellen"));
						assertTrue(page.content().contains("CC BY 4.0"));
						link(page, "Historische KNMI-waarnemingen").click();
						heading(page, "Historische KNMI-waarnemingen").waitFor();
						assertEquals(2, page.locator("svg circle").count());
						assertKeyboardChartScroll(page);
						assertEquals(0, page.locator("svg polyline").count());
						assertTrue(page.content().contains("Meetgat"));
						assertFalse(page.content().contains("geen lokale sensormeting"));
						assertFalse(page.content().contains("Geen neerslagsommen"));
						assertFalse(page.content().contains("geen aanvragen bij KNMI door deze pagina"));
						if (javascript) {
							page.locator("#weather-range").selectOption("4d");
							button(page, "Toepassen").click();
							page.waitForCondition(() -> page.url().contains("preset=4d"));
						} else {
							link(page, "4 dagen (4 × 24 uur)").click();
						}
						page.locator("#weather-metric").selectOption("pwc");
						button(page, "Toepassen").click();
						assertEquals(0, page.locator("svg").count());
						assertTrue(page.locator("#weather-history").textContent().contains("Korrelsneeuw/-hagel (code 87)"));
						page.setViewportSize(390, 844);
						assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"));
						assertTrue(external.isEmpty());
						assertNoCredentials(page.content());
						button(page, "Afmelden").click();
						heading(page, "Aanmelden").waitFor();
					}
				}
			} finally {
				for (Instant key : List.of(time, time.plusSeconds(1200))) {
					jdbc.update("DELETE FROM weather_observation WHERE measured_at=?", java.time.LocalDateTime.ofInstant(key, java.time.ZoneOffset.UTC));
				}
			}
		});
	}

	@Test
	@Timeout(180)
	void testLiveSourceRefreshPreservesFocusAndManualFallbackWithoutJavascript() {
		BrowserSmokeChecks.run(Step.DASHBOARD, () -> {
			String name = prefix + "liveuser";
			String secret = UUID.randomUUID().toString();
			credentials.add(secret);
			var service = application.getBean(UserAdministrationService.class);
			var account = service.create(name, secret, true, Set.of(Role.USER));
			var repository = application.getBean(MeasurementRepository.class);
			for (boolean javascript : new boolean[]{true, false}) {
				String id = prefix + (javascript ? "livejs" : "liveplain");
				Instant time = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
				repository.store(browserReading(id, "Initial_reading", time.minusSeconds(301), time));
				try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
						var coverage = BrowserJavascriptCoverage.capture(context)) {
					var page = context.newPage();
					page.navigate(base + "/dashboard/login");
					page.locator("#username").fill(name);
					page.locator("#password").fill(secret);
					button(page, "Aanmelden").click();
					heading(page, "Dashboard").waitFor();
					page.navigate(base + "/dashboard/sources/" + id);
					heading(page, "Initial_reading").waitFor();
					assertTrue(page.content().contains("Verouderde meting"));
					assertEquals(9, page.locator("[data-source] .calculated-values dd").count());
					assertEquals(0, page.locator(".reading-trend").count());
					assertEquals("Humidex", page.locator(".calculated-values dt").nth(5).textContent());
					assertEquals(" index", page.locator(".calculated-values dd .unit").nth(5).textContent());
					if (javascript) {
						page.clock().install();
						page.locator("#live-refresh").focus();
					}
					repository.store(browserReading(id, "Updated_reading", time.minusSeconds(5), time).toBuilder()
							.temperature(new BigDecimal("30")).humidity(new BigDecimal("50")).build());
					repository.store(browserReading(id, "Late_backlog", time.minusSeconds(600), time.plusSeconds(1)));
					if (javascript) {
						page.waitForResponse(response -> response.url().endsWith("/dashboard/sources/" + id)
										&& response.request().headerValue("HX-Request") != null,
								() -> page.clock().runFor(10000));
					} else {
						link(page, "Vernieuwen").click();
					}
					heading(page, "Updated_reading").waitFor();
					assertFalse(page.content().contains("Late_backlog"));
					assertTrue(page.content().contains("Recente meting"));
					assertFalse(page.content().contains("Geen verbindingsstatus."));
					assertFalse(page.content().contains("Recente meting — geen verbindingsstatus"));
					assertEquals("64.21", page.locator("[data-reading='calculated-2']").textContent());
					assertEquals("36.24", page.locator("[data-reading='calculated-5']").textContent());
					assertNoCredentials(page.content());
					if (javascript) {
						assertEquals("live-refresh", page.evaluate("document.activeElement.id"));
						assertEquals("up", page.locator("[data-reading='temperature'] ~ .reading-trend").getAttribute("data-direction"));
						assertEquals("up", page.locator("[data-reading='calculated-2'] ~ .reading-trend").getAttribute("data-direction"));
						assertEquals("equal", page.locator("[data-reading='gas'] ~ .reading-trend").getAttribute("data-direction"));
						repository.store(browserReading(id, "Lower_reading", time.minusSeconds(1), time).toBuilder()
								.temperature(new BigDecimal("20")).build());
						page.waitForResponse(response -> response.url().endsWith("/dashboard/sources/" + id)
										&& response.request().headerValue("HX-Request") != null,
								() -> link(page, "Vernieuwen").click());
						heading(page, "Lower_reading").waitFor();
						assertEquals("down", page.locator("[data-reading='temperature'] ~ .reading-trend").getAttribute("data-direction"));
						verifyRealPollingFailures(page, id);
					} else {
						assertEquals(0, page.locator(".reading-trend").count());
					}
					page.setViewportSize(390, 844);
					assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"));
					if (javascript) {
						long actor = application.getBean(nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository.class)
								.findByUsername(username).orElseThrow().id();
						service.setEnabled(actor, account.id(), false);
						page.waitForResponse(response -> response.url().endsWith("/dashboard/sources/" + id)
										&& response.status() == 401, () -> page.clock().runFor(10000));
						heading(page, "Aanmelden").waitFor();
						assertEquals(0, page.locator("[data-source]").count());
						service.setEnabled(actor, account.id(), true);
					} else {
						button(page, "Afmelden").click();
						heading(page, "Aanmelden").waitFor();
					}
				}
			}
		});
	}

	@Test
	@Timeout(90)
	void testTrendsCompareOnlySuccessfulVisibleRefreshesAndKeepExactDecimalsAndSourceIdentity() {
		BrowserSmokeChecks.run(Step.DASHBOARD, () -> {
			try (var context = browser.newContext(); var coverage = BrowserJavascriptCoverage.capture(context)) {
				var page = context.newPage();
				page.clock().install();
				page.clock().pauseAt("2030-01-01T00:00:00Z");
				String initial = trendReading("A", "temperature", "-1.00")
						+ trendReading("A", "gas", "9999999999999999.98")
						+ trendReading("A", "calculated-0", "Niet berekenbaar");
				page.setContent("<div data-live-view><p data-live-status></p><div id='live-values'>" + initial + "</div></div>");
				loadScript(page, "/dashboard-polling-fixture.js");
				loadScript(page, "/static/admin/dashboard.js");
				page.clock().runFor(10000);
				String changed = trendReading("A", "temperature", "-0.99")
						+ trendReading("A", "gas", "9999999999999999.99")
						+ trendReading("A", "calculated-0", "10.00")
						+ trendReading("B", "temperature", "20.00");
				page.evaluate("html => window.completePoll(200, html)", changed);
				assertEquals(2, page.locator(".reading-trend[data-direction='up']").count());
				assertEquals(0, page.locator("[data-source='B'] .reading-trend").count());
				assertEquals(0, page.locator("[data-reading='calculated-0'] ~ .reading-trend").count());
				assertEquals("Gestegen sinds de vorige verversing",
						page.locator(".reading-trend").first().getAttribute("aria-label"));
				page.clock().runFor(10000);
				page.evaluate("window.completePoll(503)");
				assertEquals(2, page.locator(".reading-trend[data-direction='up']").count());
				page.clock().runFor(20000);
				page.evaluate("window.hideDashboard(true)");
				page.evaluate("html => window.completePoll(200, html)", initial);
				assertEquals(2, page.locator(".reading-trend[data-direction='up']").count());
				page.evaluate("window.hideDashboard(false)");
				page.clock().runFor(1);
				String next = trendReading("A", "temperature", "-0.99")
						+ trendReading("A", "gas", "9999999999999999.98")
						+ trendReading("A", "calculated-0", "Niet berekenbaar");
				page.evaluate("html => window.completePoll(200, html)", next);
				assertEquals(1, page.locator(".reading-trend[data-direction='equal']").count());
				assertEquals(1, page.locator(".reading-trend[data-direction='down']").count());
				assertEquals(0, page.locator("[data-reading='calculated-0'] ~ .reading-trend").count());
				page.clock().runFor(10000);
				page.evaluate("window.completePoll(403)");
				assertEquals(0, page.locator("[data-source], .reading-trend").count());
			}
		});
	}

	private static String trendReading(String source, String metric, String value) {
		return "<article data-source='" + source + "'><dl><dd><span data-reading='" + metric
				+ "' data-value='" + value + "'>" + value + "</span></dd></dl></article>";
	}

	private void verifyRealPollingFailures(Page page, String id) {
		// Exercise the real HTMX fetch lifecycle, not just the virtual-time policy harness.
		// Freeze wall-clock advancement between browser commands, including at the timeout boundary.
		page.clock().pauseAt((String) page.evaluate("new Date(Date.now() + 1000).toISOString()"));
		// This case tests request timing, not CSS settling; default-delay focus is covered above.
		page.evaluate("window.htmx.config.defaultSettleDelay = 0");
		var requests = new AtomicInteger();
		var held = new AtomicReference<Route>();
		page.evaluate("""
				() => {
				  window.completedPolls = 0;
				  document.querySelector('[data-live-view]').addEventListener('htmx:finally:request', () => {
				    window.completedPolls++;
				  });
				}
				""");
		String path = base + "/dashboard/sources/" + id;
		page.route(path, route -> {
			switch (requests.incrementAndGet()) {
				case 1 -> route.fulfill(new Route.FulfillOptions().setStatus(503).setContentType("text/html")
						.setBody("<p>Tijdelijk niet beschikbaar</p>"));
				case 2 -> route.abort();
				case 3, 5 -> held.set(route);
				default -> route.resume();
			}
		});
		try {
			link(page, "Vernieuwen").click();
			page.waitForCondition(() -> completedPolls(page) == 1);
			assertEquals(1, heading(page, "Lower_reading").count());
			assertTrue(page.locator("[data-live-status]").textContent().contains("20 s"));
			page.clock().runFor(19999);
			assertEquals(1, requests.get());
			page.clock().runFor(1);
			page.waitForCondition(() -> completedPolls(page) == 2);
			assertEquals(1, heading(page, "Lower_reading").count());
			assertTrue(page.locator("[data-live-status]").textContent().contains("40 s"));
			page.clock().runFor(39999);
			assertEquals(2, requests.get());
			page.clock().runFor(1);
			page.waitForCondition(() -> held.get() != null);
			page.clock().runFor(14999);
			assertEquals(2, ((Number) page.evaluate("window.completedPolls")).intValue());
			page.clock().runFor(1);
			page.waitForCondition(() -> completedPolls(page) == 3);
			assertEquals(1, heading(page, "Lower_reading").count());
			assertTrue(page.locator("[data-live-status]").textContent().contains("80 s"));
			try {
				held.get().fulfill(new Route.FulfillOptions().setStatus(200).setContentType("text/html")
						.setBody("<h1>Expired polling response</h1>"));
			} catch (PlaywrightException cancelled) {
				// Chromium can already have discarded the timed-out route.
			}
			assertEquals(0, heading(page, "Expired polling response").count());
			page.clock().runFor(79999);
			assertEquals(3, requests.get());
			page.clock().runFor(1);
			page.waitForCondition(() -> completedPolls(page) == 4);
			assertEquals(4, requests.get());
			assertEquals(1, heading(page, "Lower_reading").count());
			assertTrue(page.locator("[data-live-status]").textContent().contains("10 s"));
			held.set(null);
			page.evaluate("""
					() => {
					  window.testHidden = false;
					  Object.defineProperty(document, 'hidden', { configurable: true, get: () => window.testHidden });
					}
					""");
			link(page, "Vernieuwen").click();
			page.waitForCondition(() -> held.get() != null);
			page.evaluate("window.testHidden = true; document.dispatchEvent(new Event('visibilitychange'))");
			held.get().fulfill(new Route.FulfillOptions().setStatus(200).setContentType("text/html")
					.setBody("<h1>Hidden polling response</h1>"));
			page.waitForCondition(() -> completedPolls(page) == 5);
			assertEquals(0, heading(page, "Hidden polling response").count());
			assertEquals(1, heading(page, "Lower_reading").count());
			page.clock().runFor(300000);
			assertEquals(5, requests.get());
			page.evaluate("window.testHidden = false; document.dispatchEvent(new Event('visibilitychange'))");
			page.clock().runFor(1);
			page.waitForCondition(() -> completedPolls(page) == 6);
			assertEquals(6, requests.get());
		} finally {
			page.evaluate("delete document.hidden");
			page.evaluate("window.htmx.config.defaultSettleDelay = 1");
			page.unroute(path);
			page.clock().resume();
		}
	}

	private int completedPolls(Page page) {
		return ((Number) page.evaluate("window.completedPolls")).intValue();
	}

	@Test
	@Timeout(90)
	void testDashboardPollingPolicyHasOneInflightBackoffVisibilityAndAuthorizationStop() {
		BrowserSmokeChecks.run(Step.DASHBOARD, () -> {
			try (var context = browser.newContext(); var coverage = BrowserJavascriptCoverage.capture(context)) {
				var page = context.newPage();
				page.clock().install();
				page.clock().pauseAt("2030-01-01T00:00:00Z");
				page.setContent("<main id='content'><div data-live-view><p data-live-status></p>"
						+ "<div id='live-values'>original-success</div></div></main>");
				loadScript(page, "/dashboard-polling-fixture.js");
				loadScript(page, "/static/admin/admin.js");
				loadScript(page, "/static/admin/dashboard.js");
				page.clock().runFor(9999);
				assertEquals(0, ((Number) page.evaluate("window.pollCount")).intValue());
				page.clock().runFor(1);
				assertEquals(1, ((Number) page.evaluate("window.pollCount")).intValue());
				page.clock().runFor(200000);
				assertEquals(1, ((Number) page.evaluate("window.pollCount")).intValue());
				for (int delay : new int[]{20000, 40000, 80000, 80000}) {
					page.evaluate(delay == 20000 ? "window.completePoll(0)" : "window.completePoll(503)");
					assertEquals(false, page.evaluate("window.lastSwap"));
					assertEquals("original-success", page.locator("#live-values").textContent());
					assertTrue(page.locator("[data-live-status]").textContent().contains("Niet ververst"));
					int count = ((Number) page.evaluate("window.pollCount")).intValue();
					page.clock().runFor(delay - 1);
					assertEquals(count, ((Number) page.evaluate("window.pollCount")).intValue());
					page.clock().runFor(1);
					assertEquals(count + 1, ((Number) page.evaluate("window.pollCount")).intValue());
				}
				page.evaluate("window.completePoll(200)");
				assertEquals("new-success", page.locator("#live-values").textContent());
				int count = ((Number) page.evaluate("window.pollCount")).intValue();
				page.clock().runFor(9999);
				assertEquals(count, ((Number) page.evaluate("window.pollCount")).intValue());
				page.clock().runFor(1);
				assertEquals(count + 1, ((Number) page.evaluate("window.pollCount")).intValue());
				page.evaluate("window.hideDashboard(true)");
				page.evaluate("window.completePoll(200)");
				assertEquals(false, page.evaluate("window.lastSwap"));
				page.clock().runFor(300000);
				assertEquals(count + 1, ((Number) page.evaluate("window.pollCount")).intValue());
				page.evaluate("window.hideDashboard(false)");
				page.clock().runFor(1);
				assertEquals(count + 2, ((Number) page.evaluate("window.pollCount")).intValue());
				page.evaluate("window.completePoll(403)");
				assertEquals("", page.locator("#live-values").textContent());
				page.clock().runFor(300000);
				page.evaluate("window.hideDashboard(true); window.hideDashboard(false)");
				page.clock().runFor(300000);
				assertEquals(count + 2, ((Number) page.evaluate("window.pollCount")).intValue());
			}
		});
	}

	@Test
	@Timeout(180)
	void testHistoricalFiltersGraphOnlyPeriodsAndOlderResponsesWithAndWithoutJavascript() {
		BrowserSmokeChecks.run(Step.DASHBOARD, () -> {
			String name = prefix + "historyuser";
			String secret = UUID.randomUUID().toString();
			credentials.add(secret);
			application.getBean(UserAdministrationService.class).create(name, secret, true, Set.of(Role.USER));
			String id = prefix + "history";
			Instant time = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).minusSeconds(7200);
			var repository = application.getBean(MeasurementRepository.class);
			for (int index = 0; index < 105; index++) {
				repository.store(browserReading(id, "History_fixture", time.plusSeconds(index), time.plusSeconds(index + 1)));
			}
			for (boolean javascript : new boolean[]{true, false}) {
				try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
						var coverage = BrowserJavascriptCoverage.capture(context)) {
					var page = context.newPage();
					page.navigate(base + "/dashboard/login");
					page.locator("#username").fill(name);
					page.locator("#password").fill(secret);
					button(page, "Aanmelden").click();
					heading(page, "Dashboard").waitFor();
					page.navigate(base + "/dashboard/sources/" + id);
					link(page, "Historische meetgegevens").click();
					heading(page, "Historische meetgegevens").waitFor();
					assertEquals(0, page.locator("#history-view table, #history-next").count());
					assertEquals(1, page.getByLabel("Rapportage venster", new Page.GetByLabelOptions().setExact(true)).count());
					assertEquals(0, page.getByLabel("Verstreken tijd").count());
					if (javascript) {
						page.evaluate("window.historyFlowMarker = 1");
					}
					page.locator("#history-metric").selectOption("humidity");
					if (javascript) {
						page.waitForResponse(response -> response.url().contains("/history?")
										&& response.request().headerValue("HX-Request") != null,
								() -> page.locator("#history-submit").click());
					} else {
						page.locator("#history-submit").click();
					}
					heading(page, "Relatieve vochtigheid (%)").waitFor();
					assertTrue(page.url().contains("metric=humidity"));
					assertFalse(page.url().contains("range="));
					if (javascript) {
						assertEquals(1, ((Number) page.evaluate("window.historyFlowMarker")).intValue());
						assertEquals("history-submit", page.evaluate("document.activeElement.id"));
						var held = new AtomicReference<Route>();
						page.route("**/history?**", route -> {
							if (route.request().url().contains("metric=temperature")) {
								held.set(route);
							} else {
								route.resume();
							}
						});
						page.locator("#history-metric").selectOption("temperature");
						page.waitForRequest(request -> request.url().contains("metric=temperature"),
								() -> page.locator("#history-submit").click());
						page.locator("#history-metric").selectOption("air_pressure");
						page.waitForResponse(response -> response.url().contains("metric=air_pressure"),
								() -> page.locator("#history-submit").click());
						heading(page, "Druk (hPa)").waitFor();
						assertTrue(held.get() != null);
						try {
							held.get().fulfill(new Route.FulfillOptions().setStatus(200).setContentType("text/html")
									.setBody("<section id='history-view'><h1>Outdated selection</h1></section>"));
						} catch (PlaywrightException cancelled) {
							// hx-sync correctly aborts the older request; its route may already be gone.
						}
						assertEquals(0, heading(page, "Outdated selection").count());
						assertTrue(page.url().contains("metric=air_pressure"));
						page.unroute("**/history?**");
						String previousUrl = page.url();
						page.route("**/history?**", Route::abort);
						page.locator("#history-metric").selectOption("humidity");
						page.locator("#history-submit").click();
						page.waitForCondition(() -> page.locator("#request-feedback").isVisible());
						assertEquals(previousUrl, page.url());
						assertEquals(1, heading(page, "Druk (hPa)").count());
						page.unroute("**/history?**");
						page.waitForResponse(response -> response.url().contains("metric=humidity"),
								() -> page.locator("#history-submit").click());
						heading(page, "Relatieve vochtigheid (%)").waitFor();
						assertTrue(page.locator("#request-feedback").isHidden());
						// History traversal must reload a complete page, with its scripts and fresh session checks.
						page.goBack();
						heading(page, "Druk (hPa)").waitFor();
						assertEquals("air_pressure", page.locator("#history-metric").inputValue());
						assertEquals("undefined", page.evaluate("typeof window.historyFlowMarker"));
						page.goForward();
						heading(page, "Relatieve vochtigheid (%)").waitFor();
						assertEquals("humidity", page.locator("#history-metric").inputValue());
						page.route("**/history?**", route -> route.fulfill(new Route.FulfillOptions()
								.setStatus(503).setContentType("text/html")
								.setBody("<section id='history-view'><h1 id='error-title'>Tijdelijk niet beschikbaar</h1></section>")));
						page.locator("#history-submit").click();
						heading(page, "Tijdelijk niet beschikbaar").waitFor();
						assertEquals(0, page.locator("svg, [data-live-success]").count());
						page.unroute("**/history?**");
						page.navigate(base + "/dashboard/sources/" + id + "/history");
						heading(page, "Historische meetgegevens").waitFor();
					}
					assertEquals(0, page.locator("#history-view table, #history-next").count());
					link(page, "Periodeoverzicht").click();
					heading(page, "Periodeoverzicht").waitFor();
					assertFalse(page.url().contains("cursor="));
					page.locator("#history-period").selectOption("month");
					assertEquals(1, page.getByLabel("Aggregatie niveau", new Page.GetByLabelOptions().setExact(true)).count());
					page.locator("#history-submit").click();
					page.waitForCondition(() -> page.url().contains("period=month"));
					assertTrue(page.content().contains("Gedeeltelijke periode"));
					assertTrue(page.content().contains("Gemiddelde"));
					assertTrue(page.content().contains("Gasweerstand"));
					page.setViewportSize(390, 844);
					assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"));
					assertNoCredentials(page.content());
					page.locator("[data-window-details] summary").click();
					page.locator("#history-from").fill("2020-01-01T00:00:00Z");
					page.locator("#history-to").fill("2020-01-02T00:00:00Z");
					page.locator("#history-submit").click();
					page.getByText("Geen metingen in dit rapportage venster.", new Page.GetByTextOptions().setExact(true)).waitFor();
					assertEquals(0, page.locator("svg").count());
					page.locator("[data-window-details] summary").click();
					page.locator("#history-from").fill("2020-01-01T00:00:00");
					page.locator("#history-submit").click();
					heading(page, "Controleer je invoer").waitFor();
					assertEquals(0, page.locator("svg").count());
					link(page, "Terug naar dashboard").click();
					heading(page, "Dashboard").waitFor();
					button(page, "Afmelden").click();
					heading(page, "Aanmelden").waitFor();
				}
			}
		});
	}

	@Test
	@Timeout(180)
	void testSensorHistoryPresetsBecomeConcreteAndSurviveMetricAggregationAndHistoryChanges() {
		BrowserSmokeChecks.run(Step.HISTORY, () -> {
			String name = prefix + "windowuser";
			String secret = UUID.randomUUID().toString();
			credentials.add(secret);
			application.getBean(UserAdministrationService.class).create(name, secret, true, Set.of(Role.USER));
			String source = prefix + "window";
			var now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
			application.getBean(MeasurementRepository.class).store(browserReading(source, "Window_fixture", now, now));
			for (boolean javascript : new boolean[]{true, false}) {
				try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
						var coverage = BrowserJavascriptCoverage.capture(context)) {
					var page = context.newPage();
					page.setDefaultTimeout(15000);
					page.navigate(base + "/login");
					page.locator("#username").fill(name);
					page.locator("#password").fill(secret);
					button(page, "Aanmelden").click();
					heading(page, "Dashboard").waitFor();
					var mixed = mixedWindowRequests(page);
					for (String preset : List.of("1h", "24h", "7d", "30d")) {
						page.navigate(base + "/dashboard/sources/" + source + "/history");
						if (javascript) {
							page.locator("#history-range").selectOption(preset);
							assertTrue(page.locator("#history-from").isDisabled());
							applyWindowFilters(page);
							page.waitForCondition(() -> page.url().contains("from="));
							page.waitForCondition(() -> page.url().contains("preset=" + preset));
						} else {
							String label = switch (preset) {
								case "1h" -> "1 uur";
								case "24h" -> "24 uur";
								case "7d" -> "7 dagen (7 × 24 uur)";
								default -> "30 dagen (30 × 24 uur)";
							};
							link(page, label).click();
						}
						var bounds = windowBounds(page, "history");
						long hours = switch (preset) {
							case "1h" -> 1;
							case "24h" -> 24;
							case "7d" -> 168;
							default -> 720;
						};
						assertEquals(hours, java.time.Duration.between(Instant.parse(bounds.get(0)), Instant.parse(bounds.get(1))).toHours());
						assertEquals(preset, page.locator("#history-range").inputValue());
						assertEquals(1, page.locator("[data-window-form]").count());
						assertEquals(1, page.locator("select[name=metric]").count());
						assertEquals(1, button(page, "Toepassen").count());
						page.locator("#history-metric").selectOption("humidity");
						applyWindowFilters(page);
						heading(page, "Relatieve vochtigheid (%)").waitFor();
						assertEquals(bounds, windowBounds(page, "history"));
						assertFalse(page.url().contains("range="));
						assertEquals(preset, page.locator("#history-range").inputValue());
						navigateWindowHistory(page, false);
						page.waitForCondition(() -> page.locator("#history-metric").inputValue().equals("temperature"));
						assertEquals(bounds, windowBounds(page, "history"));
						assertEquals(preset, page.locator("#history-range").inputValue());
						navigateWindowHistory(page, true);
						page.waitForCondition(() -> page.locator("#history-metric").inputValue().equals("humidity"));
						assertEquals(bounds, windowBounds(page, "history"));
						assertEquals(preset, page.locator("#history-range").inputValue());
						link(page, "Vaste link").click();
						assertEquals(bounds, windowBounds(page, "history"));
						link(page, "Periodeoverzicht").click();
						heading(page, "Periodeoverzicht").waitFor();
						assertEquals(bounds, windowBounds(page, "history"));
						assertEquals(preset, page.locator("#history-range").inputValue());
						page.locator("#history-period").selectOption("month");
						applyWindowFilters(page);
						page.waitForCondition(() -> page.url().contains("period=month"));
						assertEquals(bounds, windowBounds(page, "history"));
						navigateWindowHistory(page, false);
						page.waitForCondition(() -> page.locator("#history-period").inputValue().equals("day"));
						assertEquals(bounds, windowBounds(page, "history"));
						navigateWindowHistory(page, true);
						page.waitForCondition(() -> page.locator("#history-period").inputValue().equals("month"));
						assertEquals(bounds, windowBounds(page, "history"));
						assertEquals("humidity", page.locator("#history-metric").inputValue());
						assertEquals(preset, page.locator("#history-range").inputValue());
						page.reload();
						assertEquals(bounds, windowBounds(page, "history"));
						assertEquals(preset, page.locator("#history-range").inputValue());
						page.setViewportSize(390, 844);
						assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"));
						assertEquals(0, page.locator("#history-view > table").count());
					}
					// A new quick choice also works when submitted from the periods view itself.
					if (javascript) {
						page.locator("#history-range").selectOption("1h");
						applyWindowFilters(page);
						page.waitForCondition(() -> page.url().contains("preset=1h"));
					} else {
						link(page, "1 uur").click();
					}
					assertEquals("1h", page.locator("#history-range").inputValue());
					if (javascript) {
						page.locator("#history-range").selectOption("custom");
					}
					page.locator("[data-window-details]").evaluate("details => details.open = true");
					page.locator("#history-from").fill(now.minusSeconds(86400).toString());
					page.locator("#history-to").fill(now.toString());
					applyWindowFilters(page);
					page.waitForCondition(() -> page.locator("#history-range").inputValue().equals("custom"));
					assertFalse(link(page, "Vaste link").getAttribute("href").contains("preset="));
					page.reload();
					assertEquals("custom", page.locator("#history-range").inputValue());
					assertEquals(0, mixed.get(), "Preset and concrete boundaries must never be submitted together");
				}
			}
		});
	}

	@Test
	@Timeout(120)
	void testWeatherHistoryUsesOneMetricAndPreservesExplicitWindowWithAndWithoutJavascript() {
		BrowserSmokeChecks.run(Step.HISTORY, () -> {
			String name = prefix + "weatherwindow";
			String secret = UUID.randomUUID().toString();
			credentials.add(secret);
			application.getBean(UserAdministrationService.class).create(name, secret, true, Set.of(Role.USER));
			for (boolean javascript : new boolean[]{true, false}) {
				try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
						var coverage = BrowserJavascriptCoverage.capture(context)) {
					var page = context.newPage();
					page.setDefaultTimeout(15000);
					page.navigate(base + "/login");
					page.locator("#username").fill(name);
					page.locator("#password").fill(secret);
					button(page, "Aanmelden").click();
					heading(page, "Dashboard").waitFor();
					var mixed = mixedWindowRequests(page);
					page.navigate(base + "/dashboard/weather/history?range=4d");
					var bounds = windowBounds(page, "weather");
					assertEquals(4, java.time.Duration.between(Instant.parse(bounds.get(0)), Instant.parse(bounds.get(1))).toDays());
					assertEquals("4d", page.locator("#weather-range").inputValue());
					assertEquals(1, page.locator("[data-window-form]").count());
					assertEquals(1, page.locator("[name=metric]").count());
					assertEquals(1, button(page, "Toepassen").count());
					page.locator("#weather-metric").selectOption("pwc");
					// Open the advanced controls with the keyboard; there is still only one metric and submit.
					page.locator("[data-window-details] summary").focus();
					page.keyboard().press("Enter");
					assertTrue(page.locator("#weather-from").isVisible());
					page.locator("#weather-from").fill("2026-10-25T02:00:00+02:00");
					page.locator("#weather-to").fill("2026-10-25T03:00:00+01:00");
					applyWindowFilters(page);
					page.waitForCondition(() -> page.url().contains("metric=pwc"));
					var explicit = List.of("2026-10-25T00:00:00Z", "2026-10-25T02:00:00Z");
					assertEquals(explicit, windowBounds(page, "weather"));
					assertEquals("custom", page.locator("#weather-range").inputValue());
					assertFalse(page.url().contains("range="));
					page.locator("#weather-metric").selectOption("ta");
					applyWindowFilters(page);
					page.waitForCondition(() -> page.url().contains("metric=ta"));
					assertEquals(explicit, windowBounds(page, "weather"));
					page.goBack();
					page.waitForCondition(() -> page.locator("#weather-metric").inputValue().equals("pwc"));
					assertEquals(explicit, windowBounds(page, "weather"));
					page.goForward();
					page.waitForCondition(() -> page.locator("#weather-metric").inputValue().equals("ta"));
					assertEquals(explicit, windowBounds(page, "weather"));
					assertEquals(0, mixed.get());
				}
			}
		});
	}

	@Test
	@Timeout(180)
	void testHistoricalFilterErrorsCanBeCorrectedInPlaceWithAndWithoutJavascript() {
		BrowserSmokeChecks.run(Step.HISTORY, () -> {
			String name = prefix + "recoverviewer";
			String secret = UUID.randomUUID().toString();
			credentials.add(secret);
			application.getBean(UserAdministrationService.class).create(name, secret, true, Set.of(Role.USER));
			String source = prefix + "recoverwindow";
			var now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
			application.getBean(MeasurementRepository.class).store(browserReading(source, "Recovery_fixture", now, now));
			for (boolean javascript : new boolean[]{true, false}) {
				try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
						var coverage = BrowserJavascriptCoverage.capture(context)) {
					var page = context.newPage();
					page.setDefaultTimeout(15000);
					page.navigate(base + "/login");
					page.locator("#username").fill(name);
					page.locator("#password").fill(secret);
					button(page, "Aanmelden").click();
					heading(page, "Dashboard").waitFor();
					page.navigate(base + "/dashboard/sources/" + source + "/periods?range=24h&period=hour");
					var bounds = windowBounds(page, "history");
					page.locator("[data-window-details] summary").click();
					String invalid = bounds.get(0).substring(0, bounds.get(0).length() - 1);
					page.locator("#history-from").fill(invalid);
					page.locator("#history-metric").selectOption("humidity");
					submitRecoveryFilters(page, 400);
					assertEquals(invalid, page.locator("#history-from").inputValue());
					assertEquals(bounds.get(1), page.locator("#history-to").inputValue());
					assertEquals("humidity", page.locator("#history-metric").inputValue());
					assertEquals("hour", page.locator("#history-period").inputValue());
					assertTrue(page.locator("#history-view").textContent().contains(source));
					assertEquals("true", page.locator("#history-from").getAttribute("aria-invalid"));
					assertTrue(page.locator("#history-from").getAttribute("aria-describedby").contains("history-from-error"));
					assertEquals(0, page.locator("svg").count(), "Old data must not remain as the failed selection");
					assertEquals(1, page.locator("[data-window-form]").count());
					page.locator("#history-from").fill(bounds.get(0));
					submitRecoveryFilters(page, 200);
					assertEquals(bounds, windowBounds(page, "history"));
					assertEquals(1, page.locator("svg").count());
					assertKeyboardChartScroll(page);
					page.locator("#history-period").selectOption("minute");
					submitRecoveryFilters(page, 400);
					assertEquals(bounds, windowBounds(page, "history"));
					assertEquals("minute", page.locator("#history-period").inputValue());
					assertTrue(page.locator("#history-period-error").textContent().contains("600"));
					page.locator("#history-from").fill(Instant.parse(bounds.get(1)).minusSeconds(600).toString());
					submitRecoveryFilters(page, 200);
					assertEquals("minute", page.locator("#history-period").inputValue());
					assertEquals("humidity", page.locator("#history-metric").inputValue());
					assertNoCredentials(page.content());
				}
			}
		});
	}

	@Test
	@Timeout(120)
	void testWeatherFilterTyposAndOversizedWindowCanBeCorrectedInPlaceWithoutLosingMetric() {
		BrowserSmokeChecks.run(Step.HISTORY, () -> {
			String name = prefix + "recoverweather";
			String secret = UUID.randomUUID().toString();
			credentials.add(secret);
			application.getBean(UserAdministrationService.class).create(name, secret, true, Set.of(Role.USER));
			for (boolean javascript : new boolean[]{true, false}) {
				try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
						var coverage = BrowserJavascriptCoverage.capture(context)) {
					var page = context.newPage();
					page.setDefaultTimeout(15000);
					page.navigate(base + "/login");
					page.locator("#username").fill(name);
					page.locator("#password").fill(secret);
					button(page, "Aanmelden").click();
					heading(page, "Dashboard").waitFor();
					page.navigate(base + "/dashboard/weather/history?range=4d");
					var bounds = windowBounds(page, "weather");
					page.locator("[data-window-details] summary").click();
					String invalid = bounds.get(0).substring(0, bounds.get(0).length() - 1);
					page.locator("#weather-from").fill(invalid);
					page.locator("#weather-metric").selectOption("rh");
					submitRecoveryFilters(page, 400);
					assertEquals(invalid, page.locator("#weather-from").inputValue());
					assertEquals(bounds.get(1), page.locator("#weather-to").inputValue());
					assertEquals("rh", page.locator("#weather-metric").inputValue());
					assertEquals("true", page.locator("#weather-from").getAttribute("aria-invalid"));
					assertEquals(0, page.locator("svg").count());
					page.locator("#weather-from").fill(bounds.get(0));
					submitRecoveryFilters(page, 200);
					assertEquals(bounds, windowBounds(page, "weather"));
					page.locator("[data-window-details] summary").click();
					String oversized = Instant.parse(bounds.get(1)).minus(java.time.Duration.ofDays(5)).toString();
					page.locator("#weather-from").fill(oversized);
					submitRecoveryFilters(page, 400);
					assertEquals(oversized, page.locator("#weather-from").inputValue());
					assertTrue(page.locator("#weather-from-error").textContent().contains("vier"));
					page.locator("#weather-from").fill(Instant.parse(bounds.get(1)).minus(java.time.Duration.ofDays(3)).toString());
					submitRecoveryFilters(page, 200);
					assertEquals("rh", page.locator("#weather-metric").inputValue());
					assertNoCredentials(page.content());
				}
			}
		});
	}

	private void submitRecoveryFilters(Page page, int status) {
		page.locator("[data-window-form]").evaluate("form => form.dataset.browserBeforeFilter = 'true'");
		var response = page.waitForResponse(result -> result.request().method().equals("GET")
						&& (result.url().contains("/history?") || result.url().contains("/periods?")),
				() -> button(page, "Toepassen").click());
		assertEquals(status, response.status());
		page.waitForCondition(() -> page.locator("[data-browser-before-filter]").count() == 0);
		if (status == 400) {
			heading(page, "Controleer je invoer").waitFor();
			assertRenderedTitlesAndLabels(page);
			page.waitForFunction("document.activeElement.id === 'filter-errors'");
			assertCurrentNavigation(page, "Hoofdnavigatie",
					page.url().startsWith(base + "/dashboard/weather/") ? "KNMI" : "Sensors",
					page.url().startsWith(base + "/dashboard/weather/") ? "page" : "location");
		} else {
			assertEquals(0, page.locator("#filter-errors").count());
		}
	}

	private static void assertRenderedTitlesAndLabels(Page page) {
		assertEquals(1, page.locator("head title").count());
		assertFalse(page.title().isBlank());
		assertEquals(Boolean.TRUE, page.evaluate("""
				() => [...document.querySelectorAll('input, select, textarea')].every(input =>
				  ['hidden', 'submit', 'button', 'reset'].includes(input.type) || input.labels.length > 0)
				"""));
	}

	private static void assertKeyboardChartScroll(Page page) {
		page.setViewportSize(390, 844);
		var chart = page.locator(".chart-scroll");
		assertEquals("region", chart.getAttribute("role"));
		assertFalse(chart.getAttribute("aria-label").isBlank());
		assertEquals("0", chart.getAttribute("tabindex"));
		chart.focus();
		chart.press("ArrowRight");
		page.waitForCondition(() -> ((Number) chart.evaluate("element => element.scrollLeft")).doubleValue() > 0);
		page.setViewportSize(1280, 720);
	}

	@Test
	@Timeout(180)
	void testHttpAccountFiltersRemainIndependentAcrossTabsAndSurviveCancelAndRoleChanges() {
		BrowserSmokeChecks.run(Step.HTTP_ACCOUNT, () -> {
			for (boolean javascript : new boolean[]{true, false}) {
				String first = prefix + (javascript ? "filterhttpjs" : "filterhttpplain");
				String second = first + "other";
				var users = application.getBean(UserAdministrationService.class);
				users.create(first, UUID.randomUUID().toString(), true, Set.of(Role.SENSOR));
				users.create(second, UUID.randomUUID().toString(), false, Set.of(Role.USER));
				try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
						var coverage = BrowserJavascriptCoverage.capture(context)) {
					var a = context.newPage();
					login(a);
					var b = context.newPage();
					openAccountFilters(a, "/admin/ui/users", first, "role", "SENSOR", "enabled");
					openAccountFilters(b, "/admin/ui/users", second, "role", "USER", "disabled");
					link(a, first).click();
					link(b, second).click();
					assertTrue(a.url().contains("overview="));
					assertTrue(b.url().contains("overview="));
					assertRenderedTitlesAndLabels(a);
					link(a, "Rollen wijzigen…").click();
					assertTrue(a.locator("input[name=overview]").inputValue().contains("role=SENSOR"));
					assertEquals(Boolean.TRUE, a.evaluate("""
							() => [...document.querySelectorAll('input[name="overview"]')]
							  .every(input => input.type === 'hidden')
							"""));
					link(a, "Terug naar account").click();
					link(a, "Terug naar resultaten").click();
					assertAccountFilters(a, "/admin/ui/users", first, "role", "SENSOR", "enabled");
					link(b, "Wachtwoord vervangen…").click();
					link(b, "Terug naar resultaten").click();
					assertAccountFilters(b, "/admin/ui/users", second, "role", "USER", "disabled");
					link(a, "HTTP-account toevoegen").click();
					link(a, "Annuleren").click();
					assertAccountFilters(a, "/admin/ui/users", first, "role", "SENSOR", "enabled");
					link(a, first).click();
					link(a, "Rollen wijzigen…").click();
					a.locator("#role-USER").check();
					a.locator("#role-SENSOR").uncheck();
					assertEquals(0, a.locator("input[name=confirmed]").count());
					assertFalse(a.locator("main").textContent().contains("Gevolgen voor toegang en metingen"));
					button(a, "Rollen opslaan").click();
					assertAccountFilters(a, "/admin/ui/users", first, "role", "SENSOR", "enabled");
					assertEquals(0, link(a, first).count(), "Do not silently change a filter to keep the edited account visible");
					assertTrue(a.locator("[role=status]").textContent().contains("De rollen zijn bijgewerkt"));
					assertAccountFilters(b, "/admin/ui/users", second, "role", "USER", "disabled");
					assertEquals(1, link(b, second).count());
					assertNoCredentials(a.content());
					logout(a);
				}
			}
		});
	}

	@Test
	@Timeout(180)
	void testMqttAccountFiltersRemainIndependentAcrossTabsAndSurviveCancelAndStatusChanges() {
		BrowserSmokeChecks.run(Step.HTTP_ACCOUNT, () -> {
			for (boolean javascript : new boolean[]{true, false}) {
				String first = prefix + (javascript ? "filtermqttjs" : "filtermqttplain");
				String second = first + "other";
				var mqtt = application.getBean(nl.tufa.poc.bme680.identity.application.MqttAdministrationService.class);
				mqtt.createDevice(first, first);
				mqtt.createService(second);
				try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
						var coverage = BrowserJavascriptCoverage.capture(context)) {
					var a = context.newPage();
					login(a);
					var b = context.newPage();
					openAccountFilters(a, "/admin/ui/mqtt-identities", first, "kind", "DEVICE", "enabled");
					openAccountFilters(b, "/admin/ui/mqtt-identities", second, "kind", "SERVICE", "enabled");
					link(a, first).click();
					link(b, second).click();
					link(a, "Verbindingsgeheim vervangen…").click();
					link(a, "Annuleren").click();
					assertAccountFilters(a, "/admin/ui/mqtt-identities", first, "kind", "DEVICE", "enabled");
					link(b, "Account permanent verwijderen…").click();
					link(b, "Annuleren").click();
					assertAccountFilters(b, "/admin/ui/mqtt-identities", second, "kind", "SERVICE", "enabled");
					link(a, first).click();
					link(a, "Terug naar resultaten").click();
					assertAccountFilters(a, "/admin/ui/mqtt-identities", first, "kind", "DEVICE", "enabled");
					link(a, "Apparaataccount toevoegen").click();
					link(a, "Annuleren").click();
					assertAccountFilters(a, "/admin/ui/mqtt-identities", first, "kind", "DEVICE", "enabled");
					link(a, first).click();
					var form = a.locator("form[action$='/enabled']");
					form.locator("..").locator("summary").click();
					form.locator("input[name=confirmed]").check();
					button(a, "Account uitschakelen").click();
					assertAccountFilters(a, "/admin/ui/mqtt-identities", first, "kind", "DEVICE", "enabled");
					assertEquals(0, link(a, first).count());
					assertTrue(a.locator("[role=status]").textContent().contains("De accountstatus is bijgewerkt"));
					assertAccountFilters(b, "/admin/ui/mqtt-identities", second, "kind", "SERVICE", "enabled");
					assertEquals(1, link(b, second).count());
					assertNoCredentials(a.content());
					logout(a);
				}
			}
		});
	}

	@Test
	@Timeout(180)
	void testFilteredMqttProvisioningKeepsOverviewContextWithoutReissuingSecrets() {
		BrowserSmokeChecks.run(Step.MQTT_CREATE, () -> {
			for (boolean javascript : new boolean[]{true, false}) {
				try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
						var coverage = BrowserJavascriptCoverage.capture(context)) {
					var page = context.newPage();
					login(page);
					String search = prefix + "noresult";
					openAccountFilters(page, "/admin/ui/mqtt-identities", search, "kind", "DEVICE", "enabled");
					var creates = countPosts(page, "/admin/ui/mqtt-identities/devices");
					String name = prefix + (javascript ? "ctxissuejs" : "ctxissueplain");
					for (boolean cancel : List.of(true, false)) {
						link(page, "Apparaataccount toevoegen").click();
						String token = page.locator("input[name=overview]").inputValue();
						page.locator("#username").fill(name);
						page.locator("#deviceId").fill(name);
						button(page, "Verder naar controleren").click();
						heading(page, "Account controleren").waitFor();
						assertEquals(token, page.locator("input[name=overview]").inputValue());
						if (cancel) {
							link(page, "Annuleren").click();
							assertAccountFilters(page, "/admin/ui/mqtt-identities", search, "kind", "DEVICE", "enabled");
							assertEquals(0, creates.get());
						} else {
							confirm(page);
							button(page, "Account aanmaken en geheim tonen").click();
							String secret = issuedSecret(page);
							assertFalse(page.locator("#secret-exit").getAttribute("href").contains(secret));
							page.locator("#secret-exit").click();
							assertAccountFilters(page, "/admin/ui/mqtt-identities", search, "kind", "DEVICE", "enabled");
							assertEquals(0, link(page, name).count());
							assertTrue(page.locator("[role=status]").textContent().contains("Het MQTT-account is aangemaakt"));
							assertSecretAbsent(page, secret);
							assertEquals(1, creates.get());
							page.reload();
							assertEquals(1, creates.get(), "Read-only return/refresh must not repeat credential issuance");
							assertNoCredentials(page.content());
						}
					}
					logout(page);
				}
			}
		});
	}

	private void openAccountFilters(Page page, String root, String search, String facetKey, String facet, String status) {
		page.navigate(base + root);
		page.locator("#q").fill(search);
		page.locator("#" + facetKey).selectOption(facet);
		page.locator("#status").selectOption(status);
		button(page, "Toepassen").click();
		assertAccountFilters(page, root, search, facetKey, facet, status);
	}

	private void assertAccountFilters(Page page, String root, String search, String facetKey, String facet, String status) {
		heading(page, root.endsWith("/users") ? "Gebruikers en HTTP-clients" : "MQTT-accounts").waitFor();
		assertTrue(page.url().startsWith(base + root + "?"));
		assertEquals(search, page.locator("#q").inputValue());
		assertEquals(facet, page.locator("#" + facetKey).inputValue());
		assertEquals(status, page.locator("#status").inputValue());
	}

	@Test
	@Timeout(180)
	void testCurrentNavigationAcrossAllDashboardViewsFiltersRefreshAndHistoryWithoutJavascriptDependency() {
		BrowserSmokeChecks.run(Step.HISTORY, () -> {
			String name = prefix + "navviewer";
			String secret = UUID.randomUUID().toString();
			credentials.add(secret);
			application.getBean(UserAdministrationService.class).create(name, secret, true, Set.of(Role.USER));
			String source = prefix + "navsource";
			var now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
			application.getBean(MeasurementRepository.class).store(browserReading(source, "Navigation_fixture", now, now));
			for (boolean javascript : List.of(true, false)) {
				try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
						var coverage = BrowserJavascriptCoverage.capture(context)) {
					var page = context.newPage();
					page.setDefaultTimeout(15000);
					page.navigate(base + "/login");
					page.locator("#username").fill(name);
					page.locator("#password").fill(secret);
					button(page, "Aanmelden").click();
					heading(page, "Dashboard").waitFor();
					assertCurrentNavigation(page, "Hoofdnavigatie", "Home", "page");
					assertEquals(0, page.locator("nav[aria-label='Meetgegevens'] [aria-current]").count());
					assertEquals(0, link(page, "Beheer").count());
					page.navigate(base + "/dashboard/sources/" + source);
					assertCurrentNavigation(page, "Hoofdnavigatie", "Navigation_fixture · " + source, "page");
					assertCurrentNavigation(page, "Meetgegevens", "Actuele waarden", "page");
					page.locator("nav[aria-label='Meetgegevens']").evaluate("nav => nav.dataset.browserNavMarker = 'true'");
					link(page, "Vernieuwen").click();
					page.waitForCondition(() -> page.locator("[data-browser-nav-marker]").count() == 0);
					assertCurrentNavigation(page, "Meetgegevens", "Actuele waarden", "page");
					link(page, "Historische meetgegevens").click();
					heading(page, "Historische meetgegevens").waitFor();
					assertCurrentNavigation(page, "Hoofdnavigatie", "Sensors", "location");
					assertCurrentNavigation(page, "Meetweergave", "Historische meetgegevens", "page");
					assertEquals(null, link(page, "Vaste link").getAttribute("aria-current"));
					page.locator("#history-metric").selectOption("humidity");
					applyWindowFilters(page);
					assertCurrentNavigation(page, "Meetweergave", "Historische meetgegevens", "page");
					if (javascript) {
						page.waitForFunction("document.activeElement.id === 'history-submit'");
					}
					link(page, "Periodeoverzicht").click();
					heading(page, "Periodeoverzicht").waitFor();
					assertCurrentNavigation(page, "Meetweergave", "Periodeoverzicht", "page");
					page.goBack();
					heading(page, "Historische meetgegevens").waitFor();
					assertCurrentNavigation(page, "Meetweergave", "Historische meetgegevens", "page");
					page.goForward();
					heading(page, "Periodeoverzicht").waitFor();
					assertCurrentNavigation(page, "Meetweergave", "Periodeoverzicht", "page");
					page.locator("#history-period").selectOption("month");
					applyWindowFilters(page);
					assertCurrentNavigation(page, "Meetweergave", "Periodeoverzicht", "page");
					page.navigate(base + "/dashboard/weather");
					heading(page, "KNMI-waarnemingen").waitFor();
					assertCurrentNavigation(page, "Hoofdnavigatie", "KNMI", "page");
					assertCurrentNavigation(page, "KNMI-weergave", "Vernieuwen uit eigen opslag", "page");
					link(page, "Historische KNMI-waarnemingen").click();
					heading(page, "Historische KNMI-waarnemingen").waitFor();
					assertCurrentNavigation(page, "Hoofdnavigatie", "KNMI", "page");
					assertCurrentNavigation(page, "KNMI-weergave", "Historische KNMI-waarnemingen", "page");
					assertEquals(null, link(page, "Vaste link").getAttribute("aria-current"));
					page.goBack();
					heading(page, "KNMI-waarnemingen").waitFor();
					assertCurrentNavigation(page, "Hoofdnavigatie", "KNMI", "page");
					page.goForward();
					heading(page, "Historische KNMI-waarnemingen").waitFor();
					assertCurrentNavigation(page, "Hoofdnavigatie", "KNMI", "page");
					page.locator("#weather-metric").selectOption("pwc");
					applyWindowFilters(page);
					assertCurrentNavigation(page, "KNMI-weergave", "Historische KNMI-waarnemingen", "page");
					page.setViewportSize(390, 844);
					assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"));
					page.locator(".skip-link").focus();
					page.keyboard().press("Enter");
					page.waitForFunction("document.activeElement.id === 'content'");
					assertEquals(0, link(page, "Beheer").count());
					assertNoCredentials(page.content());
				}
			}
		});
	}

	private void assertCurrentNavigation(Page page, String group, String label, String current) {
		openMenu(page);
		var navigation = page.getByRole(AriaRole.NAVIGATION, new Page.GetByRoleOptions().setName(group).setExact(true));
		assertEquals(1, navigation.locator("[aria-current]").count(), "One current item per navigation group");
		var selected = navigation.locator("a[aria-current]");
		assertEquals(label, selected.textContent());
		assertEquals(current, selected.getAttribute("aria-current"));
		var primary = page.locator("nav[aria-label='Hoofdnavigatie'] a[aria-current]");
		Object background = primary.evaluate("node => getComputedStyle(node).backgroundColor");
		assertFalse("rgba(0, 0, 0, 0)".equals(background));
		assertEquals(background, selected.evaluate("node => getComputedStyle(node).backgroundColor"));
	}

	private void navigateWindowHistory(Page page, boolean forward) {
		// HTMX history uses a deferred full reload. Do not read the previous document's controls.
		page.evaluate("document.documentElement.dataset.windowHistoryPending = 'true'");
		if (forward) {
			page.goForward();
		} else {
			page.goBack();
		}
		page.locator("html[data-window-history-pending]").waitFor(new Locator.WaitForOptions()
				.setState(com.microsoft.playwright.options.WaitForSelectorState.DETACHED));
		page.locator("[data-window-form]").waitFor();
	}

	private void applyWindowFilters(Page page) {
		page.locator("[data-window-form]").evaluate("form => form.dataset.browserBeforeFilter = 'true'");
		button(page, "Toepassen").click();
		// URL updates alone can precede the HTMX swap; wait for the actual new server-rendered form.
		page.waitForCondition(() -> page.locator("[data-browser-before-filter]").count() == 0);
	}

	private List<String> windowBounds(Page page, String id) {
		return List.of(page.locator("#" + id + "-from").inputValue(), page.locator("#" + id + "-to").inputValue());
	}

	private AtomicInteger mixedWindowRequests(Page page) {
		var count = new AtomicInteger();
		page.onRequest(request -> {
			if (request.url().contains("range=") && (request.url().contains("from=") || request.url().contains("to="))) {
				count.incrementAndGet();
			}
		});
		return count;
	}

	private void loadScript(Page page, String resource) throws Exception {
		try (var stream = getClass().getResourceAsStream(resource)) {
			page.addScriptTag(new Page.AddScriptTagOptions().setContent(new String(stream.readAllBytes(), StandardCharsets.UTF_8)));
		}
	}

	private Measurement browserReading(String id, String label, Instant measuredAt, Instant receivedAt) {
		return new Measurement(id, label, measuredAt, receivedAt, new BigDecimal("21.125"),
				new BigDecimal("45.5"), new BigDecimal("1013.25"), new BigDecimal("12.34"), new BigDecimal("3.3"));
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
				try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(javascript));
						var coverage = BrowserJavascriptCoverage.capture(context)) {
					context.addCookies(List.of(new Cookie("JSESSIONID", "test-legacy-session")
							.setDomain("127.0.0.1").setPath("/admin/ui").setHttpOnly(true).setSameSite(SameSiteAttribute.LAX)));
					var page = context.newPage();
					page.navigate(base + "/dashboard/login");
					heading(page, "Aanmelden").waitFor();
					assertTrue(context.cookies().stream().noneMatch(cookie ->
							cookie.name.equals("JSESSIONID") && cookie.path.equals("/admin/ui")),
							"Dashboard login must retire the old path-scoped cookie");
					page.locator("#username").fill(name);
					page.locator("#password").fill(secret);
					button(page, "Aanmelden").click();
					heading(page, "Dashboard").waitFor();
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
					link(page, "Home").click();
					heading(page, "Dashboard").waitFor();
					button(page, "Afmelden").click();
					heading(page, "Aanmelden").waitFor();
					page.navigate(base + "/admin/ui");
					heading(page, "Aanmelden").waitFor();
					assertTrue(page.url().contains("/login"), "Logout must end login for both interfaces");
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
			try (var context = browser.newContext(); var coverage = BrowserJavascriptCoverage.capture(context)) {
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
				assertEquals(0, page.locator("input[name=confirmed]").count());
				assertFalse(page.locator("main").textContent().contains("Gevolgen voor toegang en metingen"));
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
			try (var context = browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(false));
					var coverage = BrowserJavascriptCoverage.capture(context)) {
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
				link(page, "Rollen wijzigen…").click();
				assertEquals(0, page.locator("input[name=confirmed]").count());
				assertFalse(page.locator("main").textContent().contains("Gevolgen voor toegang en metingen"));
				page.locator("#role-USER").check();
				button(page, "Rollen opslaan").click();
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

	@Test
	@Timeout(120)
	void testMqttTransportFailureAndTimeoutOfferReadOnlyRecoveryWithoutRetrying() {
		BrowserSmokeChecks.run(Step.HTTP_ACCOUNT, () -> {
			try (var context = browser.newContext(); var coverage = BrowserJavascriptCoverage.capture(context)) {
				var page = context.newPage();
				login(page);
				createDevice(page, prefix + "uncertain");
				String secret = issuedSecret(page);
				link(page, "Geheimweergave verlaten en account bekijken").click();
				String detail = page.url();
				var mutations = countPosts(page, "/enabled");
				var rotations = countPosts(page, "/credentials");
				var creates = countPosts(page, "/devices");
				for (boolean timeout : new boolean[]{false, true}) {
					var form = page.locator("form[action$='/enabled']");
					String nonce = form.locator("input[name=nonce]").inputValue();
					assertTrue(page.locator("#request-feedback").isHidden());
					form.locator("..").locator("summary").click();
					assertTrue(form.locator("..").textContent().contains("Alle MQTT-verbindingen worden tijdelijk onderbroken"));
					form.locator("input[name=confirmed]").check();
					var held = new AtomicReference<Route>();
					page.route(detail + "/enabled", route -> {
						if (timeout) {
							held.set(route);
						} else {
							route.abort();
						}
					});
					if (timeout) {
						// Exercise HTMX's real timeout lifecycle without a slow test or server mutation.
						form.evaluate("form => form.setAttribute('hx-config', '{\"timeout\":1000}')");
						page.clock().pauseAt((String) page.evaluate("new Date(Date.now() + 1000).toISOString()"));
					}
					int before = mutations.get();
					button(page, "Account uitschakelen").click();
					if (timeout) {
						page.waitForCondition(() -> held.get() != null);
						page.clock().runFor(1000);
					}
					page.waitForCondition(() -> page.locator("#request-feedback").isVisible());
					assertEquals("alert", page.locator("#request-feedback").getAttribute("role"));
					assertEquals("request-feedback", page.evaluate("document.activeElement.id"));
					assertTrue(page.locator("#request-feedback").textContent().contains("de uitkomst kan onzeker zijn"));
					assertEquals(detail, page.url());
					assertEquals(nonce, form.locator("input[name=nonce]").inputValue());
					assertEquals(1, heading(page, "Toegangsrechten").count());
					assertSecretAbsent(page, secret);
					if (timeout) {
						page.clock().runFor(30000);
						try {
							held.get().abort();
						} catch (PlaywrightException cancelled) {
							// Chromium may already have discarded the timed-out request.
						}
						page.clock().resume();
					}
					assertEquals(before + 1, mutations.get(), "No automatic mutation retry");
					page.unroute(detail + "/enabled");
					var recovered = page.waitForResponse(response -> response.url().equals(detail),
							() -> link(page, "Actuele accountgegevens bekijken").click());
					assertEquals("GET", recovered.request().method());
					assertTrue(page.locator("#request-feedback").isHidden());
					assertFalse(nonce.equals(form.locator("input[name=nonce]").inputValue()));
					assertFalse(form.locator("input[name=confirmed]").isChecked());
					assertEquals(1, page.locator("details:not([open]) form[action$='/enabled']").count());
					assertEquals(before + 1, mutations.get());
					assertEquals(0, rotations.get(), "Recovery must not issue a secret");
					assertEquals(0, creates.get());
					assertNoCredentials(page.content());
				}
				logout(page);
			}
		});
	}

	@Test
	@Timeout(120)
	void testMqttExpectedServerErrorsKeepTheirFeedbackInsteadOfTransportWarning() {
		BrowserSmokeChecks.run(Step.HTTP_ACCOUNT, () -> {
			try (var context = browser.newContext(); var coverage = BrowserJavascriptCoverage.capture(context)) {
				var page = context.newPage();
				login(page);
				createDevice(page, prefix + "serverfeedback");
				String secret = issuedSecret(page);
				link(page, "Geheimweergave verlaten en account bekijken").click();
				String detail = page.url();
				for (int status : new int[]{400, 409, 503}) {
					page.navigate(detail);
					var form = page.locator("form[action$='/enabled']");
					form.locator("..").locator("summary").click();
					form.locator("input[name=confirmed]").check();
					// Only the HTTP response is replaced; no broker-affecting mutation reaches the server.
					page.route(detail + "/enabled", route -> route.fulfill(new Route.FulfillOptions()
							.setStatus(status).setContentType("text/html")
							.setBody("<h1>Serverfeedback " + status + "</h1><p role='alert'>Controleer de actuele toestand.</p>")));
					button(page, "Account uitschakelen").click();
					heading(page, "Serverfeedback " + status).waitFor();
					assertEquals(0, page.locator("#request-feedback").count());
					assertSecretAbsent(page, secret);
					page.unroute(detail + "/enabled");
				}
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
			// HTMX 4 uses fresh full-page history reloads, with no browser storage cache.
			assertTrue((Boolean) page.evaluate("""
					() => localStorage.length === 0 &&
					  sessionStorage.length === 0
					"""), "HTMX must not persist page content or credentials in browser storage");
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
		var target = name.equals("KNMI") || name.equals("Remeha")
				? page.locator("nav[aria-label='Hoofdnavigatie'] > a[href='/dashboard/" + (name.equals("KNMI") ? "weather" : "remeha") + "']")
				: page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName(name).setExact(true).setIncludeHidden(true));
		revealMenuTarget(page, target);
		return name.equals("KNMI") || name.equals("Remeha") ? target
				: page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName(name).setExact(true));
	}

	private static Locator button(Page page, String name) {
		var target = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(name).setExact(true).setIncludeHidden(true));
		revealMenuTarget(page, target);
		return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(name).setExact(true));
	}

	private static void revealMenuTarget(Page page, Locator target) {
		if (target.count() == 1 && target.locator("xpath=ancestor::details[@id='app-menu']").count() == 1) openMenu(page);
	}

	private static void openMenu(Page page) {
		var menu = page.locator("#app-menu");
		if (menu.count() == 1 && menu.getAttribute("open") == null) menu.locator(":scope > summary").click();
	}

	private static Locator heading(Page page, String name) {
		return page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName(name).setExact(true));
	}
}
