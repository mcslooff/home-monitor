package nl.tufa.poc.bme680.remeha;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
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
import nl.tufa.poc.bme680.remeha.application.ReadRemeha;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyAttempt;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingKey;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthenticator;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionSettingsStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaDashboardClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotRepository;
import nl.tufa.poc.bme680.remeha.infrastructure.api.RemehaResponseReader;
import nl.tufa.poc.bme680.remeha.infrastructure.web.RemehaReadingView;
import nl.tufa.poc.bme680.remeha.infrastructure.web.RemehaReadingFilters;

/** Real session/security/template/storage path, with no possible provider calls. */
@Timeout(120)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(DatabaseFixtureExtension.class)
class RemehaReadUiIT {
	private static final String ROOT = "/dashboard/remeha";
	private static final String PASSWORD = "local-read-fixture-password";
	private static final String KEY = RemehaReadingKey.of("fixture-a");
	private static final String SOURCE = "fixture-read-source";
	private static final Instant NOW = Instant.parse("2026-12-30T12:00:00Z");
	private ConfigurableApplicationContext context;
	private MockMvc mvc;
	private JdbcTemplate jdbc;
	private RemehaSnapshotRepository snapshots;
	private UserAdministrationService users;
	private long adminId;
	private long userId;
	private final RemehaResponseReader reader = new RemehaResponseReader();

	@BeforeAll
	void start(DatabaseFixture database) throws Exception {
		assertTrue(database.isDisposable());
		int port;
		try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { port = socket.getLocalPort(); }
		var environment = new StandardServletEnvironment();
		environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
		environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
		int mqtt = port;
		context = new SpringApplicationBuilder(App.class, Providers.class).web(WebApplicationType.SERVLET).environment(environment)
				.initializers(app -> TestPropertyValues.of(database.springProperties()).and(
						"server.address=127.0.0.1", "server.port=0", "mqtt.broker.host=127.0.0.1", "mqtt.broker.port=" + mqtt,
						"mqtt.consumer.enabled=false", "mqtt.producer.enabled=false",
						"camel.component.paho.broker-url=tcp://127.0.0.1:" + mqtt,
						"remeha.collection.enabled=false", "remeha.key-file=",
						"BOOTSTRAP_ADMIN_USERNAME=read-admin", "BOOTSTRAP_ADMIN_PASSWORD=" + PASSWORD).applyTo(app))
				.run("--spring.config.location=classpath:/application.yml", "--spring.config.import=",
						"--spring.config.additional-location=");
		jdbc = new JdbcTemplate(database.dataSource());
		mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context).apply(springSecurity()).build();
		snapshots = context.getBean(RemehaSnapshotRepository.class);
		users = context.getBean(UserAdministrationService.class);
		adminId = users.list().stream().filter(u -> u.username().equals("read-admin")).findFirst().orElseThrow().id();
		userId = users.create("read-user", PASSWORD, true, Set.of(Role.USER)).id();
		users.create("read-sensor", PASSWORD, true, Set.of(Role.SENSOR));
		users.create("read-combined", PASSWORD, true, Set.of(Role.USER, Role.ADMIN));
	}

	@BeforeEach
	void reset() {
		users.setEnabled(adminId, userId, true);
		for (String table : java.util.List.of("remeha_dashboard_snapshot", "remeha_energy_period", "remeha_energy_poll")) {
			jdbc.update("DELETE FROM " + table);
		}
		jdbc.update("""
				UPDATE remeha_authentication SET enabled=TRUE,sealed_secret='synthetic-private-ciphertext',
				revision=7,authentication_blocked=FALSE,next_attempt_ms=0,lease_owner=NULL,lease_until_ms=0 WHERE id=1
				""");
		jdbc.update("""
				UPDATE remeha_collection SET source_id=?,outcome='SUCCESS',attempted_at_ms=?,succeeded_at_ms=?,
				next_attempt_ms=0,lease_owner=NULL,lease_until_ms=0,completed_owner=NULL,failures=0 WHERE id=1
				""", SOURCE, NOW.minusSeconds(600).toEpochMilli(), NOW.minusSeconds(600).toEpochMilli());
		snapshots.store(snapshot(NOW.minusSeconds(1200), "1.5"));
		snapshots.store(snapshot(NOW.minusSeconds(600), "1.8"));
	}

	@AfterEach
	void noCloudWork() {
		verifyNoInteractions(context.getBean(RemehaAuthenticator.class), context.getBean(RemehaDashboardClient.class),
				context.getBean(RemehaEnergyClient.class));
	}

	@AfterAll
	void close() { if (context != null) { context.close(); } }

	@Test
	void testUserOnlyCurrentDetailHistoryAndEnergyIncludingDirectFragmentsAndHead() throws Exception {
		mvc.perform(get(ROOT)).andExpect(status().isFound()).andExpect(header().string("Location", containsString("/login?next=")));
		mvc.perform(get(ROOT).with(httpBasic("read-user", PASSWORD))).andExpect(status().isFound());
		for (String name : java.util.List.of("read-admin", "read-sensor")) {
			var session = login(name);
			for (String path : java.util.List.of(ROOT, ROOT + "/" + KEY, ROOT + "/" + KEY + "/history", ROOT + "/" + KEY + "/energy")) {
				mvc.perform(get(path).session(session).header("HX-Request", "true")).andExpect(status().isForbidden());
				mvc.perform(head(path).session(session)).andExpect(status().isForbidden());
			}
		}
		var session = login("read-user");
		var detail = mvc.perform(get(ROOT + "/" + KEY).session(session)).andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", containsString("no-store"))).andReturn().getResponse().getContentAsString();
		assertTrue(detail.contains("Offline (volgens provider)"));
		assertTrue(detail.contains("Warmtevraag (provider)"));
		assertTrue(detail.contains("21.25"));
		assertTrue(detail.contains("Geen waarde (null)"));
		assertTrue(detail.contains("&lt;img"));
		assertFalse(detail.contains("<img src=x"));
		assertFalse(detail.contains("synthetic-private-ciphertext"));
		assertFalse(detail.contains(PASSWORD));
		mvc.perform(get(ROOT + "/" + KEY + "/history").session(session).param("metric", "ROOM_TEMPERATURE")
				.param("zone", RemehaReadingKey.of("zone-a"))).andExpect(status().isOk());
		mvc.perform(get(ROOT + "/" + KEY + "/energy").session(session).header("HX-Request", "true")).andExpect(status().isOk());
		mvc.perform(head(ROOT + "/" + KEY).session(session)).andExpect(status().isOk());
		mvc.perform(post(ROOT).session(session).with(csrf())).andExpect(status().isForbidden());
		users.setEnabled(adminId, userId, false);
		mvc.perform(get(ROOT).session(session).header("HX-Request", "true")).andExpect(status().isUnauthorized());
	}

	@Test
	void testEmptyLatestSnapshotDoesNotReuseOlderApplianceOrZoneValues() throws Exception {
		var empty = reader.dashboard("{\"appliances\":[]}".getBytes(StandardCharsets.UTF_8), NOW.minusSeconds(60));
		snapshots.store(new RemehaSnapshot(SOURCE, empty));
		var session = login("read-user");
		String html = mvc.perform(get(ROOT).session(session)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		assertTrue(html.contains("Nog geen apparaatwaarden beschikbaar"));
		assertFalse(html.contains("21.25"));
		mvc.perform(get(ROOT + "/" + KEY).session(session)).andExpect(status().isNotFound());
		var history = mvc.perform(get(ROOT + "/" + KEY + "/history").session(session)).andExpect(status().isOk()).andReturn();
		assertTrue(history.getResponse().getContentAsString().contains("Apparaat ontbreekt in deze collectie"));
	}

	@Test
	void testHistoryPaginationAndValidationDoNotSilentlyTruncateOrEchoInputs() throws Exception {
		for (int i = 1; i <= 21; i++) { snapshots.store(snapshot(NOW.minusSeconds(i * 60L + 1), Integer.toString(i))); }
		var session = login("read-user");
		var result = mvc.perform(get(ROOT + "/" + KEY + "/history").session(session)).andExpect(status().isOk()).andReturn();
		var view = (RemehaReadingView.History) result.getModelAndView().getModel().get("history");
		assertEquals(20, view.rows().size());
		assertTrue(view.nextBefore() != null);
		assertTrue(view.overview().complete());
		assertEquals(23, view.overview().rows().size());
		assertEquals(20, view.coverage().count());
		assertEquals(23, view.overview().coverage().count());
		String html = result.getResponse().getContentAsString();
		assertTrue(html.contains("id=\"remeha-overview-chart\""));
		assertFalse(html.contains("id=\"remeha-page-chart\""));
		var next = mvc.perform(get(ROOT + "/" + KEY + "/history").session(session).param("from", view.from()).param("to", view.to())
				.param("before", view.nextBefore())).andExpect(status().isOk()).andReturn();
		var nextView = (RemehaReadingView.History) next.getModelAndView().getModel().get("history");
		assertEquals(view.overview().chart(), nextView.overview().chart());
		assertFalse(view.coverage().shownFrom().equals(nextView.coverage().shownFrom()));
		for (String metric : java.util.List.of("operatingMode", "private-fixture-input")) {
			var invalid = mvc.perform(get(ROOT + "/" + KEY + "/history").session(session).param("metric", metric))
					.andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
			assertFalse(invalid.contains(metric));
		}
		mvc.perform(get(ROOT + "/" + KEY + "/history").session(session).param("range", "24h", "31d")).andExpect(status().isBadRequest());
		mvc.perform(get(ROOT + "/" + KEY + "/history").session(session).param("from", NOW.minus(Duration.ofDays(32)).toString())
				.param("to", NOW.toString())).andExpect(status().isBadRequest());
	}

	@Test
	void testLargeOverviewRefusalRendersDetailChartAndFullBudgetRendersAllExactOverviewRows() throws Exception {
		for (int i = 1; i <= 1537; i++) snapshots.store(snapshot(NOW.minusSeconds(i * 600L + 1), "1.8"));
		var session = login("read-user");
		var limited = mvc.perform(get(ROOT + "/" + KEY + "/history").session(session).param("range", "31d"))
				.andExpect(status().isOk()).andReturn();
		String html = limited.getResponse().getContentAsString();
		var view = (RemehaReadingView.History) limited.getModelAndView().getModel().get("history");
		assertFalse(view.overview().complete());
		assertTrue(html.contains("id=\"remeha-page-chart\""));
		assertFalse(html.contains("id=\"remeha-overview-chart\""));
		assertTrue(html.contains("meer dan 1536"));
		assertEquals(20, view.rows().size());
		assertTrue(view.nextBefore() != null);
		var complete = mvc.perform(get(ROOT + "/" + KEY + "/history").session(session)
				.param("from", NOW.minusSeconds(1534 * 600L + 1).toString()).param("to", NOW.toString()))
				.andExpect(status().isOk()).andReturn();
		var full = (RemehaReadingView.History) complete.getModelAndView().getModel().get("history");
		assertTrue(full.overview().complete());
		assertEquals(1536, full.overview().rows().size());
		assertEquals(1536, full.overview().chart().points().size());
		assertEquals(20, full.rows().size());
		System.out.println("Full 1536-point overview rendered HTML bytes: " + complete.getResponse().getContentAsByteArray().length);
	}

	@Test
	void testLocalFilterErrorsKeepSelectionAndAllowCorrectionOnTheSameScreen() throws Exception {
		var session = login("read-user");
		String selection = "ROOM_TEMPERATURE:" + RemehaReadingKey.of("zone-a");
		var invalid = mvc.perform(get(ROOT + "/" + KEY + "/history").session(session).param("selection", selection)
				.param("from", "2026-03-29T02:30").param("to", "2026-03-30T00:00"))
				.andExpect(status().isBadRequest()).andReturn();
		String html = invalid.getResponse().getContentAsString();
		var form = (RemehaReadingFilters.Form) invalid.getModelAndView().getModel().get("filters");
		assertEquals(selection, form.selection());
		assertEquals("2026-03-30T00:00:00", form.to());
		assertTrue(html.contains("id=\"remeha-filter-errors\""));
		assertTrue(html.contains("id=\"remeha-error-from\""));
		assertTrue(html.contains("aria-invalid=\"true\""));
		assertTrue(html.contains("Woonkamer"));
		assertFalse(html.contains("id=\"remeha-history-table\""));
		var corrected = mvc.perform(get(ROOT + "/" + KEY + "/history").session(session).param("selection", selection)
				.param("from", "2026-03-29T03:30").param("to", form.to()))
				.andExpect(status().isOk()).andReturn();
		var fixed = (RemehaReadingFilters.Form) corrected.getModelAndView().getModel().get("filters");
		assertEquals(Instant.parse("2026-03-29T01:30:00Z"), fixed.start());
		assertEquals(Instant.parse("2026-03-29T22:00:00Z"), fixed.end());
	}

	@Test
	void testEnergyCategorySwitchDoesNotSilentlyShortenDatesOrUseGenericErrorPage() throws Exception {
		var session = login("read-user");
		var invalid = mvc.perform(get(ROOT + "/" + KEY + "/energy").session(session).param("granularity", "DAILY")
				.param("from", "2026-01-01T00:00").param("to", "2026-12-30T00:00"))
				.andExpect(status().isBadRequest()).andReturn();
		var form = (RemehaReadingFilters.Form) invalid.getModelAndView().getModel().get("filters");
		assertEquals("2026-01-01T00:00:00", form.from());
		assertEquals("2026-12-30T00:00:00", form.to());
		assertEquals("DAILY", form.granularity());
		assertTrue(invalid.getResponse().getContentAsString().contains("id=\"remeha-error-to\""));
		assertFalse(invalid.getResponse().getContentAsString().contains("id=\"remeha-energy-table\""));
		mvc.perform(get(ROOT + "/" + KEY + "/energy").session(session).param("granularity", "DAILY")
				.param("from", form.from()).param("to", form.to()).param("range", "7d")).andExpect(status().isOk());
	}

	@Test
	void testEnergyContinuationKeepsCategoryAndExactWindowWithoutRepeatingPeriods() throws Exception {
		var request = RemehaEnergyRequest.recent(SOURCE, "fixture-a", Granularity.DAILY, NOW);
		var store = context.getBean(RemehaCollectionStore.class);
		for (int batch = 0; batch < 2; batch++) {
			String periods = java.util.stream.IntStream.range(batch * 64, Math.min(65, (batch + 1) * 64))
					.mapToObj(i -> "{\"timeStamp\":\"" + NOW.minusSeconds((70L - i) * 3600) + "\",\"heatingEnergyConsumed\":1}")
					.collect(java.util.stream.Collectors.joining(","));
			var response = reader.energy(("{\"data\":[" + periods + "]}").getBytes(StandardCharsets.UTF_8));
			var at = NOW.minusSeconds(3600).plusSeconds(batch * 100L);
			var claim = store.claim(at).orElseThrow();
			assertTrue(store.succeededWithEnergy(claim, 7, snapshot(at, "1.8"),
					new RemehaEnergyAttempt(request, at, response, null, null), at, Duration.ofSeconds(60)));
		}
		var session = login("read-user");
		var first = mvc.perform(get(ROOT + "/" + KEY + "/energy").session(session).param("granularity", "DAILY").param("range", "7d"))
				.andExpect(status().isOk()).andReturn();
		var page = (RemehaReadingView.Energy) first.getModelAndView().getModel().get("energy");
		assertEquals(64, page.rows().size());
		assertTrue(page.nextAfter() != null);
		assertTrue(first.getResponse().getContentAsString().contains("granularity=DAILY&amp;from="));
		var next = mvc.perform(get(ROOT + "/" + KEY + "/energy").session(session).param("granularity", page.granularity())
				.param("from", page.from()).param("to", page.to()).param("after", page.nextAfter()))
				.andExpect(status().isOk()).andReturn();
		var second = (RemehaReadingView.Energy) next.getModelAndView().getModel().get("energy");
		assertEquals(1, second.rows().size());
		assertEquals(page.from(), second.from());
		assertEquals(page.to(), second.to());
		assertFalse(page.rows().getLast().providerTime().equals(second.rows().getFirst().providerTime()));
	}

	@Test
	void testZoneContextAndPaginationStayRecognizableWithoutRevivingAbsentZoneNames() throws Exception {
		for (int i = 1; i <= 21; i++) snapshots.store(snapshot(NOW.minusSeconds(i * 60L + 1), Integer.toString(i)));
		var session = login("read-user");
		String zone = RemehaReadingKey.of("zone-a");
		var result = mvc.perform(get(ROOT + "/" + KEY + "/history").session(session)
				.param("selection", "ROOM_TEMPERATURE:" + zone).param("range", "7d"))
				.andExpect(status().isOk()).andReturn();
		var view = (RemehaReadingView.History) result.getModelAndView().getModel().get("history");
		var historyContext = (RemehaReadingView.HistoryContext) result.getModelAndView().getModel().get("context");
		assertEquals("Klimaatzone · Woonkamer", historyContext.label());
		assertTrue(historyContext.choices().stream().anyMatch(c -> c.value().startsWith("DHW_TEMPERATURE:")));
		assertTrue(result.getResponse().getContentAsString().contains("metric=ROOM_TEMPERATURE&amp;zone=" + zone));
		mvc.perform(get(ROOT + "/" + KEY + "/history").session(session).param("metric", view.metric()).param("zone", view.zone())
				.param("from", view.from()).param("to", view.to()).param("before", view.nextBefore())).andExpect(status().isOk());
		snapshots.store(new RemehaSnapshot(SOURCE, reader.dashboard("{\"appliances\":[]}".getBytes(StandardCharsets.UTF_8), NOW)));
		var historical = mvc.perform(get(ROOT + "/" + KEY + "/history").session(session).param("metric", view.metric())
				.param("zone", zone).param("from", view.from()).param("to", view.to())).andExpect(status().isOk()).andReturn();
		var historicalContext = (RemehaReadingView.HistoryContext) historical.getModelAndView().getModel().get("context");
		assertTrue(historicalContext.label().contains("niet aanwezig"));
		assertTrue(historicalContext.choices().stream().noneMatch(c -> c.label().contains("Woonkamer")));
		assertTrue(historicalContext.choices().stream().anyMatch(c -> c.value().equals("SET_POINT:" + zone)
				&& c.label().contains("Historische zone")));
	}

	@Test
	void testEnergyShowsLatestRevisionAndSeparateFailureWithoutSummingRepeatedPolls() throws Exception {
		storeEnergy(NOW.minusSeconds(3600), "1.25");
		storeEnergy(NOW.minusSeconds(3500), "2.5");
		jdbc.update("UPDATE remeha_energy_poll SET outcome='TRANSPORT',period_count=NULL WHERE granularity='DAILY'");
		jdbc.update("UPDATE remeha_collection SET outcome='SUCCESS' WHERE id=1");
		var result = mvc.perform(get(ROOT + "/" + KEY + "/energy").session(login("read-user"))
				.param("from", "2026-12-28T00:00:00Z").param("to", "2026-12-31T00:00:00Z"))
				.andExpect(status().isOk()).andReturn();
		var view = (RemehaReadingView.Energy) result.getModelAndView().getModel().get("energy");
		assertEquals("TRANSPORT", view.outcome());
		assertEquals(1, view.rows().size());
		assertEquals(2, view.rows().getFirst().revision());
		assertEquals("2.5", view.rows().getFirst().values().getFirst());
		assertEquals("Geen waarde (null)", view.rows().getFirst().values().get(1));
		assertEquals("Laatste keer ophalen geslaagd.", view.current().collectionState());
		assertTrue(result.getResponse().getContentAsString().indexOf("id=\"remeha-energy-notice\"")
				< result.getResponse().getContentAsString().indexOf("id=\"remeha-energy-table\""));
	}

	@Test
	void testAuthPauseAndFailedCredentialStateAreUnchangedByReadsAndReadServiceReconstruction() throws Exception {
		jdbc.update("UPDATE remeha_authentication SET authentication_blocked=TRUE,last_failure='AUTHENTICATION' WHERE id=1");
		var before = jdbc.queryForList("SELECT * FROM remeha_authentication");
		var session = login("read-user");
		for (int i = 0; i < 2; i++) {
			String html = mvc.perform(get(ROOT).session(session)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
			assertTrue(html.contains("De koppeling met Remeha moet opnieuw worden aangemeld"));
			mvc.perform(get(ROOT + "/" + KEY + "/history").session(session)).andExpect(status().isOk());
		}
		var recreated = new nl.tufa.poc.bme680.remeha.application.ReadRemeha(context.getBean(RemehaCollectionStore.class),
				context.getBean(nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionSettingsStore.class), snapshots,
				context.getBean(nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository.class), Clock.fixed(NOW, ZoneOffset.UTC), true);
		assertEquals(RemehaCollectionStore.Outcome.AUTHENTICATION, recreated.current().status().outcome());
		assertEquals(before, jdbc.queryForList("SELECT * FROM remeha_authentication"));
	}

	@Test
	void testCorruptStoredPayloadIsSafe503AndDoesNotTriggerProviderFallback() throws Exception {
		jdbc.update("UPDATE remeha_dashboard_snapshot SET payload='{}',payload_bytes=2");
		String html = mvc.perform(get(ROOT).session(login("read-user"))).andExpect(status().isServiceUnavailable())
				.andReturn().getResponse().getContentAsString();
		assertTrue(html.contains("tijdelijk niet leesbaar"));
		assertFalse(html.contains("synthetic-private-ciphertext"));
	}

	@Test
	void testKeyValuesAndFiltersPrecedeCollapsedDiagnosticDetails() throws Exception {
		var session = login("read-user");
		var result = mvc.perform(get(ROOT).session(session)).andExpect(status().isOk()).andReturn();
		String html = result.getResponse().getContentAsString();
		var view = (RemehaReadingView.Current) result.getModelAndView().getModel().get("remehaView");
		assertTrue(view.warnings().isEmpty());
		assertEquals("10 minuten geleden", view.collectionAge());
		assertTrue(html.contains("Woonkamer"));
		assertTrue(html.contains("Boiler"));
		assertEquals(1, html.split("Details over gegevens</summary>", -1).length - 1);
		assertTrue(html.indexOf("class=\"reading-grid remeha-key-values\"") < html.indexOf("id=\"remeha-data-details\""));
		assertFalse(java.util.regex.Pattern.compile("<details[^>]*\\bopen\\b").matcher(html).find());
		for (String route : java.util.List.of("history", "energy")) {
			String page = mvc.perform(get(ROOT + "/" + KEY + "/" + route).session(session)).andExpect(status().isOk())
					.andReturn().getResponse().getContentAsString();
			assertTrue(page.indexOf("id=\"remeha-" + (route.equals("history") ? "metric" : "granularity") + "\"")
					< page.indexOf("id=\"remeha-data-details\""));
			assertTrue(page.indexOf("id=\"remeha-" + (route.equals("history") ? "history-table" : "energy-table") + "\"")
					< page.indexOf("id=\"remeha-data-details\""));
		}
	}

	@Test
	void testWarningsStayVisibleWithRoleAppropriateNextStepsAndNoOldValueFallback() throws Exception {
		jdbc.update("UPDATE remeha_authentication SET authentication_blocked=TRUE WHERE id=1");
		var user = login("read-user");
		String html = mvc.perform(get(ROOT).session(user)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		assertTrue(html.indexOf("id=\"remeha-warnings\"") < html.indexOf("class=\"reading-grid remeha-key-values\""));
		assertTrue(html.contains("Vraag een beheerder"));
		assertFalse(html.contains("Controleer de koppeling bij Remeha instellen"));
		String combined = mvc.perform(get(ROOT).session(login("read-combined"))).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		assertTrue(combined.contains("Controleer de koppeling bij Remeha instellen"));
		jdbc.update("UPDATE remeha_authentication SET authentication_blocked=FALSE,enabled=FALSE WHERE id=1");
		String disabled = mvc.perform(get(ROOT).session(user)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		assertTrue(disabled.contains("Uitlezen is uitgeschakeld"));
		assertTrue(disabled.contains("21.25"));
		jdbc.update("DELETE FROM remeha_dashboard_snapshot");
		snapshots.store(snapshot(NOW.minusSeconds(7200), "0"));
		String stale = mvc.perform(get(ROOT).session(user)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		assertTrue(stale.contains("gegevens zijn verouderd"));
		assertFalse(stale.contains("1.8"));
	}

	private void storeEnergy(Instant at, String value) {
		var store = context.getBean(RemehaCollectionStore.class);
		var request = RemehaEnergyRequest.recent(SOURCE, "fixture-a", Granularity.DAILY, NOW);
		var response = reader.energy(("{\"data\":[{\"timeStamp\":\"2026-12-29T00:00:00Z\","
				+ "\"heatingEnergyConsumed\":" + value + ",\"hotWaterEnergyConsumed\":null}]}").getBytes(StandardCharsets.UTF_8));
		var claim = store.claim(at).orElseThrow();
		assertTrue(store.succeededWithEnergy(claim, 7, snapshot(at, "1.8"),
				new RemehaEnergyAttempt(request, at, response, null, null), at, Duration.ofSeconds(60)));
	}

	private RemehaSnapshot snapshot(Instant at, String pressure) {
		String json = """
				{"appliances":[{"applianceId":"fixture-a","houseName":"Fixture <img src=x onerror=alert(1)>",
				"applianceOnline":false,"operatingMode":"heating","currentTimestamp":"2026-12-30T11:30:00Z",
				"waterPressure":%s,"capabilityEnergyConsumption":true,
				"climateZones":[{"climateZoneId":"zone-a","applianceId":"fixture-a","name":"Woonkamer",
				"roomTemperature":21.25,"setPoint":22,"nextSetpoint":null,"activeComfortDemand":"heating"}],
				"hotWaterZones":[{"hotWaterZoneId":"water-a","applianceId":"fixture-a","name":"Boiler",
				"dhwTemperature":null,"targetSetpoint":60}]}]}
				""".formatted(pressure);
		return new RemehaSnapshot(SOURCE, reader.dashboard(json.getBytes(StandardCharsets.UTF_8), at));
	}

	private MockHttpSession login(String name) throws Exception {
		MvcResult result = mvc.perform(post("/login").with(csrf()).contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.param("username", name).param("password", PASSWORD)).andExpect(status().isFound()).andReturn();
		return (MockHttpSession) result.getRequest().getSession(false);
	}

	@TestConfiguration
	static class Providers {
		@Bean @Primary Clock readClock() { return Clock.fixed(NOW, ZoneOffset.UTC); }
		@Bean @Primary RemehaAuthenticator authenticator() { return mock(RemehaAuthenticator.class); }
		@Bean @Primary RemehaDashboardClient dashboard() { return mock(RemehaDashboardClient.class); }
		@Bean @Primary RemehaEnergyClient energy() { return mock(RemehaEnergyClient.class); }
		// Exercise an available read-only presentation while the actual worker
		// stays disabled. No fixture request may call a provider.
		@Bean @Primary
		ReadRemeha fixtureReadings(RemehaCollectionStore collection, RemehaCollectionSettingsStore settings,
				RemehaSnapshotRepository snapshots, RemehaEnergyRepository energy, Clock clock) {
			return new ReadRemeha(collection, settings, snapshots, energy, clock, true);
		}
	}
}
