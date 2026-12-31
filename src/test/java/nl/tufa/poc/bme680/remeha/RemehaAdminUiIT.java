package nl.tufa.poc.bme680.remeha;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.context.support.StandardServletEnvironment;

import nl.tufa.poc.bme680.App;
import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.DatabaseFixtureExtension;
import nl.tufa.poc.bme680.identity.application.UserAdministrationService;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.remeha.application.RemehaAuthentication;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaTokens;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthenticator;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthStore;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaCollectionSettings;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionSettingsStore;
import nl.tufa.poc.bme680.remeha.infrastructure.web.RemehaAdminView;

/** Real session/CSRF/controller/storage path; the provider is a local stub, never the Remeha cloud. */
@Timeout(120)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith({DatabaseFixtureExtension.class, OutputCaptureExtension.class})
class RemehaAdminUiIT {
	private static final String ROOT = "/admin/ui/remeha";
	private static final String PASSWORD = "local-fixture-password";
	private static final String ACCOUNT = "external-fixture@example.invalid";
	private static final String REMOTE_PASSWORD = "remote-fixture-password";
	@TempDir
	static Path directory;
	private ConfigurableApplicationContext context;
	private MockMvc mvc;
	private JdbcTemplate jdbc;
	private StubAuthenticator provider;
	private RemehaAuthentication authentication;

	@BeforeAll
	void start(DatabaseFixture database) throws Exception {
		assertTrue(database.isDisposable(), "Remeha UI checks require an isolated disposable database");
		Path keys = directory.resolve("keys");
		Files.writeString(keys, "active=fixture\nfixture=" + Base64.getEncoder().encodeToString(new byte[32]));
		int port;
		try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			port = socket.getLocalPort();
		}
		var environment = new StandardServletEnvironment();
		environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
		environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
		int mqttPort = port;
		context = new SpringApplicationBuilder(App.class, ProviderConfiguration.class)
				.web(WebApplicationType.SERVLET).environment(environment)
				.initializers(app -> TestPropertyValues.of(database.springProperties()).and(
						"server.address=127.0.0.1", "server.port=0",
						"mqtt.broker.host=127.0.0.1", "mqtt.broker.port=" + mqttPort,
						"mqtt.consumer.enabled=false", "mqtt.producer.enabled=false",
						"camel.component.paho.broker-url=tcp://127.0.0.1:" + mqttPort,
						"remeha.key-file=" + keys,
						"remeha.collection.enabled=false",
						"BOOTSTRAP_ADMIN_USERNAME=remeha-ui-admin", "BOOTSTRAP_ADMIN_PASSWORD=" + PASSWORD)
						.applyTo(app))
				.run("--spring.config.location=classpath:/application.yml", "--spring.config.import=",
						"--spring.config.additional-location=");
		mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context).apply(springSecurity()).build();
		jdbc = new JdbcTemplate(database.dataSource());
		provider = context.getBean(StubAuthenticator.class);
		authentication = context.getBean(RemehaAuthentication.class);
		var users = context.getBean(UserAdministrationService.class);
		users.create("remeha-ui-user", PASSWORD, true, Set.of(Role.USER));
		users.create("remeha-ui-sensor", PASSWORD, true, Set.of(Role.SENSOR));
	}

	@AfterAll
	void close() {
		if (context != null) {
			context.close();
		}
	}

	@BeforeEach
	void reset() {
		jdbc.update("""
				UPDATE remeha_collection_settings SET revision=0,dashboard_minutes=10,daily_minutes=60,
				monthly_minutes=1440,yearly_minutes=1440,processing_delay_minutes=60,
				daily_history_days=15,monthly_history_months=18 WHERE id=1
				""");
		jdbc.update("""
				UPDATE remeha_authentication SET revision=0,sealed_secret=NULL,enabled=FALSE,
				authentication_blocked=FALSE,next_attempt_ms=0,validated_at_ms=NULL,lease_owner=NULL,
				lease_until_ms=0,failures=0,last_failure=NULL WHERE id=1
				""");
		provider.calls.set(0);
		provider.reject = false;
		provider.entered = null;
		provider.release = null;
	}

	@Test
	void testAdminSessionCsrfAndFormOnlyBoundary() throws Exception {
		mvc.perform(get(ROOT)).andExpect(status().isFound())
				.andExpect(header().string("Location", containsString("/login?next=")));
		mvc.perform(get(ROOT).with(httpBasic("remeha-ui-admin", PASSWORD))).andExpect(status().isFound());
		for (String name : java.util.List.of("remeha-ui-user", "remeha-ui-sensor")) {
			var session = login(name);
			mvc.perform(get(ROOT).session(session)).andExpect(status().isForbidden());
			for (String action : java.util.List.of("validate", "enable", "disable", "settings")) {
				mvc.perform(post(ROOT + "/" + action).session(session).with(csrf())
						.contentType(MediaType.APPLICATION_FORM_URLENCODED)).andExpect(status().isForbidden());
			}
		}
		var admin = login("remeha-ui-admin");
		var form = form(admin);
		mvc.perform(post(ROOT + "/validate").session(admin).contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.param("nonce", nonce(form, "validationNonce")).param("revision", revision(form))
				.param("account", ACCOUNT).param("password", REMOTE_PASSWORD)).andExpect(status().isForbidden());
		assertEquals(0, provider.calls.get());
		submit(admin, form, "validate", "validationNonce").andExpect(status().isSeeOther());
		assertEquals(1, provider.calls.get());
		assertFalse(authentication.status().enabled());
	}

	@Test
	void testSettingsFormPersistsIntervalsWithCsrfNonceAndIndependentRevisionWithoutProviderCalls() throws Exception {
		var admin = login("remeha-ui-admin");
		var settings = context.getBean(RemehaCollectionSettingsStore.class);
		var authBefore = context.getBean(RemehaAuthStore.class).read();
		var form = form(admin);
		assertTrue(form.getResponse().getContentAsString().contains("DAILY — uurgegevens"));
		var parameters = post(ROOT + "/settings").session(admin).contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.param("nonce", nonce(form, "settingsNonce")).param("revision", "0")
				.param("dashboardMinutes", "20").param("dailyMinutes", "120")
				.param("monthlyMinutes", "2880").param("yearlyMinutes", "2880")
				.param("processingDelayMinutes", "90").param("dailyHistoryDays", "10").param("monthlyHistoryMonths", "12");
		mvc.perform(parameters).andExpect(status().isForbidden());
		assertEquals(RemehaCollectionSettings.defaults(), settings.current());
		mvc.perform(parameters.with(csrf())).andExpect(status().isSeeOther())
				.andExpect(header().string("Location", ROOT + "?result=settings"));
		assertEquals(new RemehaCollectionSettings(1, 20, 120, 2880, 2880, 90, 10, 12), settings.current());
		mvc.perform(parameters.with(csrf())).andExpect(header().string("Location", ROOT + "?result=STALE"));
		assertEquals(authBefore, context.getBean(RemehaAuthStore.class).read());
		assertEquals(0, provider.calls.get());
		assertTrue(form(admin).getResponse().getContentAsString().contains("value=\"90\""));
	}

	@Test
	void testSettingsValidationAndStaleConcurrentFormPreserveDatabaseAndCooldown() throws Exception {
		var admin = login("remeha-ui-admin");
		var settings = context.getBean(RemehaCollectionSettingsStore.class);
		var form = form(admin);
		mvc.perform(post(ROOT + "/settings").session(admin).with(csrf())
				.contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.param("nonce", nonce(form, "settingsNonce")).param("revision", "0")
				.param("dashboardMinutes", "10").param("dailyMinutes", "60").param("monthlyMinutes", "1440")
				.param("yearlyMinutes", "1440").param("processingDelayMinutes", "60")
				.param("dailyHistoryDays", "16").param("monthlyHistoryMonths", "18"))
				.andExpect(header().string("Location", ROOT + "?result=INPUT"));
		assertEquals(RemehaCollectionSettings.defaults(), settings.current());
		var stale = form(admin);
		jdbc.update("UPDATE remeha_collection SET outcome='RATE_LIMIT',next_attempt_ms=9999999999999 WHERE id=1");
		settings.save(new RemehaCollectionSettings(0, 20, 120, 2880, 2880, 90, 10, 12));
		mvc.perform(post(ROOT + "/settings").session(admin).with(csrf())
				.contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.param("nonce", nonce(stale, "settingsNonce")).param("revision", "0")
				.param("dashboardMinutes", "10").param("dailyMinutes", "60").param("monthlyMinutes", "1440")
				.param("yearlyMinutes", "1440").param("processingDelayMinutes", "60")
				.param("dailyHistoryDays", "15").param("monthlyHistoryMonths", "18"))
				.andExpect(header().string("Location", ROOT + "?result=STALE"));
		assertEquals(1, settings.current().revision());
		assertEquals(9999999999999L, jdbc.queryForObject("SELECT next_attempt_ms FROM remeha_collection WHERE id=1", Long.class));
		assertEquals(0, provider.calls.get());
	}

	@Test
	void testFailureSuccessAndSeparateEnableRememberOnlySessionAccount(CapturedOutput output) throws Exception {
		var admin = login("remeha-ui-admin");
		provider.reject = true;
		submit(admin, form(admin), "validate", "validationNonce")
				.andExpect(header().string("Location", ROOT + "?result=AUTHENTICATION"));
		assertNull(context.getBean(RemehaAuthStore.class).read().sealedSecret());
		var failedPage = mvc.perform(get(ROOT).param("result", "AUTHENTICATION").session(admin))
				.andExpect(status().isOk()).andReturn();
		assertSafe(failedPage, admin, output);
		assertTrue(failedPage.getResponse().getContentAsString().contains("afgewezen"));
		assertEquals(ACCOUNT, failedPage.getModelAndView().getModel().get("account"));
		assertTrue(failedPage.getResponse().getContentAsString().contains("value=\"" + ACCOUNT + "\""));
		var other = form(login("remeha-ui-admin"));
		assertEquals("", other.getModelAndView().getModel().get("account"));
		// Expire only this disposable fixture's cooldown, without waiting minutes in the test.
		jdbc.update("UPDATE remeha_authentication SET next_attempt_ms=0 WHERE id=1");
		provider.reject = false;
		submit(admin, form(admin), "validate", "validationNonce")
				.andExpect(header().string("Location", ROOT + "?result=validate"));
		assertTrue(authentication.status().configured());
		assertFalse(authentication.status().enabled());
		var savedPage = form(admin);
		var ready = (RemehaAdminView) savedPage.getModelAndView().getModel().get("adminView");
		assertEquals("Klaar voor uitlezen", ready.title());
		assertTrue(ready.canEnable());
		assertFalse(ready.credentialsOpen());
		assertSafe(savedPage, admin, output);
		assertTrue(savedPage.getResponse().getContentAsString().contains("Gevalideerde credentials opgeslagen"));
		assertTrue(savedPage.getResponse().getContentAsString().contains("Laatste geslaagde dashboardcollectie"));
		assertTrue(savedPage.getResponse().getContentAsString().contains("energieperioden hebben een eigen ophaalstatus"));
		submit(admin, savedPage, "enable", "enableNonce")
				.andExpect(header().string("Location", ROOT + "?result=enable"));
		assertTrue(authentication.status().enabled());
		assertEquals(2, provider.calls.get());
		submit(admin, form(admin), "disable", "disableNonce");
		assertFalse(authentication.status().enabled());
		mvc.perform(post("/logout").session(admin).with(csrf())).andExpect(status().isFound());
		assertTrue(admin.isInvalid());
		assertEquals("", form(login("remeha-ui-admin")).getModelAndView().getModel().get("account"));
	}

	@Test
	void testFailedReplacementRetainsPriorCredentialsAndCooldownBlocksAnotherFreshForm() throws Exception {
		var admin = login("remeha-ui-admin");
		submit(admin, form(admin), "validate", "validationNonce");
		String original = context.getBean(RemehaAuthStore.class).read().sealedSecret();
		submit(admin, form(admin), "enable", "enableNonce");
		submit(admin, form(admin), "validate", "validationNonce")
				.andExpect(header().string("Location", ROOT + "?result=BUSY"));
		assertEquals(1, provider.calls.get());
		jdbc.update("UPDATE remeha_authentication SET next_attempt_ms=0 WHERE id=1");
		provider.reject = true;
		submit(admin, form(admin), "validate", "validationNonce");
		assertEquals(original, context.getBean(RemehaAuthStore.class).read().sealedSecret());
		assertTrue(authentication.status().enabled());
		assertEquals(2, provider.calls.get());
		var replacementFailed = mvc.perform(get(ROOT).param("result", "AUTHENTICATION").session(admin))
				.andExpect(status().isOk()).andReturn();
		var failedView = (RemehaAdminView) replacementFailed.getModelAndView().getModel().get("adminView");
		assertTrue(failedView.credentialsOpen());
		assertFalse(failedView.canValidate());
		assertTrue(replacementFailed.getResponse().getContentAsString().contains("gaat uitlezen uit"));
	}

	@Test
	void testDuplicateConcurrentValidationAndDisableRejectLateSuccessfulResult() throws Exception {
		var admin = login("remeha-ui-admin");
		var initial = form(admin);
		provider.entered = new CountDownLatch(1);
		provider.release = new CountDownLatch(1);
		try (var executor = Executors.newSingleThreadExecutor()) {
			var pending = executor.submit(() -> submit(admin, initial, "validate", "validationNonce").andReturn());
			try {
				assertTrue(provider.entered.await(10, TimeUnit.SECONDS));
				submit(admin, initial, "validate", "validationNonce")
						.andExpect(header().string("Location", ROOT + "?result=STALE"));
				var busy = form(admin);
				assertTrue(((RemehaAuthentication.Status) busy.getModelAndView().getModel().get("remeha")).operationInProgress());
				var busyView = (RemehaAdminView) busy.getModelAndView().getModel().get("adminView");
				assertEquals("Aanmelden of vernieuwen bezig", busyView.title());
				assertTrue(busyView.disablePrimary());
				assertTrue(busy.getResponse().getContentAsString().contains("tokenvernieuwing bezig"));
				submit(admin, busy, "validate", "validationNonce")
						.andExpect(header().string("Location", ROOT + "?result=BUSY"));
				submit(admin, form(admin), "disable", "disableNonce");
			} finally {
				provider.release.countDown();
			}
			assertEquals(ROOT + "?result=STALE", pending.get(10, TimeUnit.SECONDS).getResponse().getHeader("Location"));
		}
		assertEquals(1, provider.calls.get());
		assertFalse(authentication.status().configured());
		assertFalse(authentication.status().enabled());
	}

	@Test
	void testPausedStatusRequiresRevalidationAndHtmxUsesSafeFullNavigation() throws Exception {
		var admin = login("remeha-ui-admin");
		submit(admin, form(admin), "validate", "validationNonce");
		authentication.authenticationRejected(authentication.status().revision());
		var page = form(admin);
		assertTrue(page.getResponse().getContentAsString().contains("Gepauzeerd"));
		var view = (RemehaAdminView) page.getModelAndView().getModel().get("adminView");
		assertEquals("Opnieuw aanmelden nodig", view.title());
		assertTrue(view.credentialsOpen());
		assertFalse(view.canEnable());
		submit(admin, page, "enable", "enableNonce")
				.andExpect(header().string("Location", ROOT + "?result=AUTHENTICATION"));
		page = form(admin);
		mvc.perform(post(ROOT + "/disable").session(admin).with(csrf()).header("HX-Request", "true")
				.contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.param("nonce", nonce(page, "disableNonce")).param("revision", revision(page)))
				.andExpect(status().isOk()).andExpect(header().string("HX-Redirect", ROOT + "?result=disable"));
		assertTrue(authentication.status().authenticationBlocked());
		assertEquals(1, provider.calls.get());
	}

	@Test
	void testFirstSetupPrecedesCollapsedAdvancedSettingsAndProcessWarningDoesNotClaimAvailability() throws Exception {
		var page = form(login("remeha-ui-admin"));
		String html = page.getResponse().getContentAsString();
		var view = (RemehaAdminView) page.getModelAndView().getModel().get("adminView");
		assertEquals("Nog niet gekoppeld", view.title());
		assertTrue(view.credentialsPrimary());
		assertTrue(html.indexOf("id=\"remeha-account\"") < html.indexOf("id=\"remeha-settings\""));
		assertTrue(html.contains("Ophalen staat uit op deze installatie"));
		assertFalse(html.contains("id=\"remeha-account-maintenance\""));
		assertFalse(java.util.regex.Pattern.compile("<details[^>]*\\bopen\\b").matcher(html).find());
		assertTrue(html.contains("/admin/ui/remeha/disable"), "Disable must still exist in supplementary actions");
		assertEquals(0, provider.calls.get());
	}

	private void assertSafe(MvcResult result, MockHttpSession session, CapturedOutput output) throws Exception {
		assertTrue(result.getFlashMap().isEmpty());
		assertTrue(result.getResponse().getHeader("Cache-Control").contains("no-store"));
		assertFalse(output.getAll().contains(ACCOUNT));
		assertFalse(String.valueOf(result.getResponse().getHeader("Location")).contains(ACCOUNT));
		for (String secret : java.util.List.of(REMOTE_PASSWORD, "fixture-access", "fixture-refresh")) {
			assertFalse(result.getResponse().getContentAsString().contains(secret));
			assertFalse(result.getModelAndView().getModel().toString().contains(secret));
			assertFalse(output.getAll().contains(secret));
			for (String name : java.util.Collections.list(session.getAttributeNames())) {
				assertFalse(name.contains(secret));
				assertFalse(String.valueOf(session.getAttribute(name)).contains(secret));
			}
		}
		assertNull(session.getAttribute("SPRING_SECURITY_SAVED_REQUEST"));
	}

	private MvcResult form(MockHttpSession session) throws Exception {
		return mvc.perform(get(ROOT).session(session)).andExpect(status().isOk()).andReturn();
	}

	private org.springframework.test.web.servlet.ResultActions submit(MockHttpSession session, MvcResult form,
			String action, String token) throws Exception {
		var request = post(ROOT + "/" + action).session(session).with(csrf())
				.contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.param("nonce", nonce(form, token)).param("revision", revision(form));
		if ("validate".equals(action)) {
			request.param("account", ACCOUNT).param("password", REMOTE_PASSWORD);
		}
		return mvc.perform(request);
	}

	private String nonce(MvcResult form, String name) {
		return (String) form.getModelAndView().getModel().get(name);
	}

	private String revision(MvcResult form) {
		return Long.toString(((RemehaAuthentication.Status) form.getModelAndView().getModel().get("remeha")).revision());
	}

	private MockHttpSession login(String name) throws Exception {
		return (MockHttpSession) mvc.perform(post("/login").with(csrf()).param("username", name).param("password", PASSWORD))
				.andExpect(status().isFound()).andReturn().getRequest().getSession(false);
	}

	@TestConfiguration
	static class ProviderConfiguration {
		@Bean
		@Primary
		StubAuthenticator localRemehaAuthenticator() {
			return new StubAuthenticator();
		}
	}

	static final class StubAuthenticator implements RemehaAuthenticator {
		private final AtomicInteger calls = new AtomicInteger();
		private volatile boolean reject;
		private volatile CountDownLatch entered;
		private volatile CountDownLatch release;

		@Override
		public RemehaTokens login(String account, String password) {
			calls.incrementAndGet();
			if (entered != null) {
				entered.countDown();
				try {
					if (!release.await(10, TimeUnit.SECONDS)) {
						throw new RemehaAuthFailure(Reason.TRANSPORT);
					}
				} catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					throw new RemehaAuthFailure(Reason.TRANSPORT);
				}
			}
			if (reject) {
				throw new RemehaAuthFailure(Reason.AUTHENTICATION);
			}
			return new RemehaTokens("fixture-access", "fixture-refresh", Instant.now().plusSeconds(3600));
		}

		@Override
		public RemehaTokens refresh(String refreshToken) {
			throw new AssertionError("The ADMIN UI must not request tokens for collection");
		}
	}
}
