package nl.tufa.poc.bme680.remeha;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import java.nio.file.Path;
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
import nl.tufa.poc.bme680.remeha.infrastructure.web.RemehaEnergySeries;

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
						"dashboard.indoor-sensor-ids=tile-sensor-a,apparent-indoor,apparent-outside,apparent-future",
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
		for (String table : java.util.List.of("remeha_dashboard_snapshot", "remeha_energy_period", "remeha_energy_poll",
				"weather_conflict", "weather_observation")) {
			jdbc.update("DELETE FROM " + table);
		}
		jdbc.update("DELETE FROM measurement WHERE device_id IN ('tile-sensor-a','tile-sensor-b','tile-sensor-c',"
				+ "'apparent-indoor','apparent-outside','apparent-future','apparent-unselected','heating-fixture',"
				+ "'heating-unnamed-a','heating-unnamed-b')");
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
					.mapToObj(i -> "{\"timeStamp\":\"" + NOW.minusSeconds((70L - i) * 3600)
							+ "\",\"heatingEnergyConsumed\":1,\"heatingEnergyDelivered\":2}")
					.collect(java.util.stream.Collectors.joining(","));
			var response = reader.energy(("{\"data\":[" + periods + "]}").getBytes(StandardCharsets.UTF_8));
			var at = NOW.minusSeconds(3600).plusSeconds(batch * 100L);
			var claim = store.claim(at).orElseThrow();
			assertTrue(store.succeededWithEnergy(claim, 7, snapshot(at, "1.8"),
					new RemehaEnergyAttempt(request, at, response, null, null), at, Duration.ofSeconds(60)));
		}
		var session = login("read-user");
		var first = mvc.perform(get(ROOT + "/" + KEY + "/energy").session(session).param("granularity", "DAILY")
				.param("series", "HEATING_DELIVERED").param("range", "7d"))
				.andExpect(status().isOk()).andReturn();
		var page = (RemehaReadingView.Energy) first.getModelAndView().getModel().get("energy");
		assertEquals(64, page.rows().size());
		assertEquals(64, page.chart().numericCount());
		assertTrue(first.getResponse().getContentAsString().contains("remeha-energy-chart-wide"));
		assertTrue(page.nextAfter() != null);
		assertTrue(first.getResponse().getContentAsString().contains("granularity=DAILY&amp;series=HEATING_DELIVERED&amp;from="));
		var next = mvc.perform(get(ROOT + "/" + KEY + "/energy").session(session).param("granularity", page.granularity())
				.param("series", page.series()).param("from", page.from()).param("to", page.to()).param("after", page.nextAfter()))
				.andExpect(status().isOk()).andReturn();
		var second = (RemehaReadingView.Energy) next.getModelAndView().getModel().get("energy");
		assertEquals(1, second.rows().size());
		assertEquals(page.from(), second.from());
		assertEquals(page.to(), second.to());
		assertEquals(page.series(), second.series());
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
		assertEquals("2.5", view.rows().getFirst().selectedValue());
		assertEquals("Uurgegevens (DAILY)", view.categoryLabel());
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

	@Test
	void testEnergySeriesErrorsAreLocalAndAllSeriesRemainSelectableWithoutNewProviderReads() throws Exception {
		storeEnergy(NOW.minusSeconds(3600), "0");
		var session = login("read-user");
		for (var series : RemehaEnergySeries.values()) {
			var page = mvc.perform(get(ROOT + "/" + KEY + "/energy").session(session).param("series", series.name()))
					.andExpect(status().isOk()).andReturn();
			var view = (RemehaReadingView.Energy) page.getModelAndView().getModel().get("energy");
			assertEquals(series.name(), view.series());
			assertEquals(series == RemehaEnergySeries.HEATING_CONSUMED ? "0"
					: series == RemehaEnergySeries.HOT_WATER_CONSUMED ? "Geen waarde (null)" : "Niet aangeleverd",
					view.rows().getFirst().selectedValue());
			assertTrue(page.getResponse().getContentAsString().contains("id=\"remeha-energy-metadata\""));
		}
		var invalid = mvc.perform(get(ROOT + "/" + KEY + "/energy").session(session).param("series", "unsupported")
				.param("granularity", "MONTHLY")).andExpect(status().isBadRequest()).andReturn();
		String html = invalid.getResponse().getContentAsString();
		assertTrue(html.contains("id=\"remeha-error-series\""));
		assertFalse(html.contains("unsupported"));
		assertFalse(html.contains("id=\"remeha-energy-table\""));
		assertEquals("MONTHLY", ((RemehaReadingFilters.Form) invalid.getModelAndView().getModel().get("filters")).granularity());
	}

	@Test
	void testCompactEnergyTableChartAndMetadataWorkInBrowserWithoutCloudOrJavascriptDependency() throws Exception {
		storeEnergyData(NOW.minusSeconds(3600), Granularity.DAILY, """
				[{"timeStamp":"2026-12-29T00:00:00Z","heatingEnergyConsumed":1.25,"heatingEnergyDelivered":2.5},
				{"timeStamp":"2026-12-29T01:00:00Z","heatingEnergyConsumed":0,"heatingEnergyDelivered":0},
				{"timeStamp":"2026-12-29T02:00:00Z","heatingEnergyConsumed":null,"heatingEnergyDelivered":null},
				{"timeStamp":"2026-12-29T03:00:00Z"},
				{"timeStamp":"2026-12-29T04:00:00Z","heatingEnergyConsumed":3.141592653589793238462643383279,"heatingEnergyDelivered":6.25}]
				""");
		storeEnergyData(NOW.minusSeconds(3500), Granularity.MONTHLY, """
				[{"timeStamp":"2026-12-27T00:00:00Z","heatingEnergyConsumed":1},
				{"timeStamp":"2026-12-28T00:00:00Z","heatingEnergyConsumed":2},
				{"timeStamp":"2026-12-29T00:00:00Z","heatingEnergyConsumed":3}]
				""");
		storeEnergyData(NOW.minusSeconds(3400), Granularity.YEARLY, """
				[{"timeStamp":"2026-10-01T00:00:00Z","heatingEnergyConsumed":10},
				{"timeStamp":"2026-11-01T00:00:00Z","heatingEnergyConsumed":20},
				{"timeStamp":"2026-12-01T00:00:00Z","heatingEnergyConsumed":30}]
				""");
		snapshots.store(new RemehaSnapshot(SOURCE, reader.dashboard("""
				{"appliances":[{"applianceId":"fixture-a","houseName":"Energievoorbeeld","capabilityEnergyConsumption":true}]}
				""".getBytes(StandardCharsets.UTF_8), NOW.minusSeconds(1))));
		String base = "http://127.0.0.1:" + ((org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext) context)
				.getWebServer().getPort();
		try (var playwright = com.microsoft.playwright.Playwright.create(new com.microsoft.playwright.Playwright.CreateOptions()
				.setEnv(java.util.Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1", "DEBUG", "", "PWDEBUG", "0")));
				var browser = playwright.chromium().launch(new com.microsoft.playwright.BrowserType.LaunchOptions().setHeadless(true))) {
			for (boolean javascript : new boolean[]{true, false}) {
				try (var browserContext = browser.newContext(new com.microsoft.playwright.Browser.NewContextOptions().setJavaScriptEnabled(javascript))) {
					var page = browserContext.newPage();
					String target = base + ROOT + "/" + KEY + "/energy";
					browserLogin(page, target);
					assertEquals("HEATING_CONSUMED", page.locator("#remeha-series").inputValue());
					assertEquals(2, page.locator("#remeha-energy-table thead th").count());
					assertEquals(5, page.locator("#remeha-energy-table tbody tr").count());
					assertEquals(2, page.locator("#remeha-energy-chart rect").count());
					assertEquals(1, page.locator("#remeha-energy-chart circle").count());
					assertEquals(2, page.locator("#remeha-energy-chart .remeha-energy-missing").count());
					assertNull(page.locator("#remeha-energy-metadata").getAttribute("open"));
					energyScreenshots(page, "hourly-consumed", javascript);
					assertKeyboardChartScroll(page);
					page.locator("#remeha-energy-metadata > summary").focus();
					page.keyboard().press("Enter");
					assertTrue(page.locator("#remeha-energy-metadata table").isVisible());
					page.locator("#remeha-series").selectOption("HEATING_DELIVERED");
					browserButton(page, "Gekozen datums tonen").click();
					assertEquals("2.5", page.locator("#remeha-energy-table tbody tr").first().locator("td").innerText());
					String selectedFrom = page.locator("#remeha-energy-from").inputValue();
					String selectedTo = page.locator("#remeha-energy-to").inputValue();
					target = page.url();
					if (page.locator("#app-menu").getAttribute("open") == null) page.locator("#app-menu > summary").click();
					browserButton(page, "Afmelden").click();
					browserLogin(page, target);
					assertEquals("HEATING_DELIVERED", page.locator("#remeha-series").inputValue());
					assertEquals(selectedFrom, page.locator("#remeha-energy-from").inputValue());
					assertEquals(selectedTo, page.locator("#remeha-energy-to").inputValue());
					page.locator("#remeha-series").selectOption("HEATING_CONSUMED");
					page.locator("#remeha-granularity").selectOption("MONTHLY");
					browserButton(page, "Gekozen datums tonen").click();
					browserButton(page, "Laatste 31 dagen").click();
					assertEquals(3, page.locator("#remeha-energy-table tbody tr").count());
					energyScreenshots(page, "daily", javascript);
					page.locator("#remeha-granularity").selectOption("YEARLY");
					browserButton(page, "Gekozen datums tonen").click();
					browserButton(page, "Laatste 730 dagen").click();
					assertEquals(3, page.locator("#remeha-energy-table tbody tr").count());
					energyScreenshots(page, "monthly", javascript);
				}
			}
		}
	}

	@Test
	void testPeriodLabelsOffsetsErrorLinksAndKeyboardChartsWithAndWithoutJavascript() {
		storeEnergy(NOW.minusSeconds(3600), "1.25");
		String base = "http://127.0.0.1:" + ((org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext) context)
				.getWebServer().getPort();
		try (var playwright = com.microsoft.playwright.Playwright.create(new com.microsoft.playwright.Playwright.CreateOptions()
				.setEnv(java.util.Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1", "DEBUG", "", "PWDEBUG", "0")));
				var browser = playwright.chromium().launch(new com.microsoft.playwright.BrowserType.LaunchOptions().setHeadless(true))) {
			for (boolean javascript : new boolean[]{true, false}) {
				try (var browserContext = browser.newContext(new com.microsoft.playwright.Browser.NewContextOptions().setJavaScriptEnabled(javascript))) {
					var page = browserContext.newPage();
					page.setViewportSize(390, 844);
					browserLogin(page, base + ROOT + "/" + KEY + "/energy");
					for (String screen : java.util.List.of("history", "energy")) {
						String target = base + ROOT + "/" + KEY + "/" + screen;
						page.navigate(target);
						assertPeriodLabels(page, screen);
						assertKeyboardChartScroll(page);
						var response = page.navigate(target + "?from=2026-10-25T02:10&to=2026-10-25T02:50");
						assertEquals(400, response.status());
						assertPeriodLabels(page, screen);
						for (String field : java.util.List.of("from", "to")) {
							String id = "remeha-" + screen + "-" + field;
							page.locator("#remeha-filter-errors a[href='#" + id + "']").click();
							assertEquals(id, java.net.URI.create(page.url()).getFragment());
							assertEquals("true", page.locator("#" + id).getAttribute("aria-invalid"));
						}
						page.locator("#remeha-" + screen + "-from-offset").selectOption("+02:00");
						page.locator("#remeha-" + screen + "-to-offset").selectOption("+01:00");
						var corrected = page.waitForResponse(result -> result.request().method().equals("GET")
								&& result.url().contains("/" + screen + "?"),
								() -> browserButton(page, "Gekozen datums tonen").click());
						assertEquals(200, corrected.status());
						page.locator("#remeha-" + screen + "-from").waitFor();
						assertPeriodLabels(page, screen);
						assertEquals("+02:00", page.locator("#remeha-" + screen + "-from-offset").inputValue());
						assertEquals("+01:00", page.locator("#remeha-" + screen + "-to-offset").inputValue());
						assertEquals(0, page.locator("#remeha-filter-errors").count());
					}
				}
			}
		}
	}

	private static void assertPeriodLabels(com.microsoft.playwright.Page page, String screen) {
		assertEquals(Boolean.TRUE, page.evaluate("""
				() => {
				  const ids = [...document.querySelectorAll('[id]')].map(element => element.id);
				  return new Set(ids).size === ids.length;
				}
				"""), "Rendered IDs must be unique");
		for (String suffix : java.util.List.of("from", "from-offset", "to", "to-offset")) {
			String id = "remeha-" + screen + "-" + suffix;
			var control = page.locator("#" + id);
			assertEquals(1, control.count());
			assertEquals(1, page.locator("label[for='" + id + "']").count());
			assertEquals(Boolean.TRUE, control.evaluate("""
					element => element.labels.length === 1 && element.labels[0].htmlFor === element.id
					  && element.labels[0].textContent.trim().length > 0
					"""), "Rendered label must name " + id);
		}
	}

	private void assertKeyboardChartScroll(com.microsoft.playwright.Page page) {
		page.setViewportSize(390, 844);
		var chart = page.locator(".chart-scroll");
		assertEquals(1, chart.count());
		assertEquals("region", chart.getAttribute("role"));
		assertFalse(chart.getAttribute("aria-label").isBlank());
		browserButton(page, "Gekozen datums tonen").focus();
		for (int tabs = 0; tabs < 20; tabs++) {
			page.keyboard().press("Tab");
			if (Boolean.TRUE.equals(chart.evaluate("element => document.activeElement === element"))) {
				break;
			}
		}
		assertEquals(Boolean.TRUE, chart.evaluate("element => document.activeElement === element"),
				"Chart must be reachable using Tab, not programmatic focus");
		page.keyboard().press("ArrowRight");
		page.waitForCondition(() -> ((Number) chart.evaluate("element => element.scrollLeft")).doubleValue() > 0);
	}

	@Test
	void testUnifiedDashboardKeepsSourcesSeparateAndReadsRemehaOnlyOnTheFirstSensorPage() throws Exception {
		var session = login("read-user");
		var response = mvc.perform(get("/dashboard").session(session)).andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", containsString("no-store"))).andReturn();
		String html = response.getResponse().getContentAsString();
		assertTrue(html.contains("id=\"sensor-section\""));
		assertTrue(html.contains("id=\"weather-section\""));
		assertTrue(html.contains("id=\"remeha-section\""));
		assertTrue(html.contains("data-local-time"));
		assertTrue(html.contains("UTC (tijdsfallback)"));
		assertFalse(html.contains("synthetic-private-ciphertext"));
		assertFalse(html.contains("<img src=x"));
		assertTrue(html.contains("room") || html.contains("ROOM_TEMPERATURE"));
		String next = mvc.perform(get("/dashboard").session(session).param("after", "A")).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		assertFalse(next.contains("id=\"weather-section\""));
		assertFalse(next.contains("id=\"remeha-section\""));
		for (String name : java.util.List.of("read-admin", "read-sensor")) {
			mvc.perform(get("/dashboard").session(login(name))).andExpect(status().isForbidden());
		}
	}

	@Test
	void testApparentTemperatureStoredRowsFullAndHxDetailsKeepStatusesTimestampsAndDataUnchanged() throws Exception {
		var measurements = context.getBean(nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.class);
		var weather = context.getBean(nl.tufa.poc.bme680.weather.domain.port.WeatherRepository.class);
		var sensor = new nl.tufa.poc.bme680.measurement.domain.model.Measurement("apparent-indoor", "Woonkamer",
				NOW.minusSeconds(301), NOW, new java.math.BigDecimal("21"), new java.math.BigDecimal("50"),
				new java.math.BigDecimal("1013"), java.math.BigDecimal.TEN, new java.math.BigDecimal("3.3"));
		measurements.store(sensor);
		// A later-arriving older row must not replace the latest source-time input.
		measurements.store(sensor.toBuilder().measuredAt(NOW.minusSeconds(3600)).temperature(new java.math.BigDecimal("28"))
				.humidity(new java.math.BigDecimal("70")).build());
		measurements.store(sensor.toBuilder().deviceId("apparent-outside").measuredAt(NOW.minusSeconds(30))
				.temperature(new java.math.BigDecimal("35.000001")).build());
		measurements.store(sensor.toBuilder().deviceId("apparent-future").measuredAt(NOW.plusSeconds(5)).build());
		measurements.store(sensor.toBuilder().deviceId("apparent-unselected").build());
		var session = login("read-user");
		var sensorSnapshot = jdbc.queryForList("SELECT * FROM measurement WHERE device_id LIKE 'apparent-%' ORDER BY id");
		for (boolean hx : new boolean[]{false, true}) {
			for (String id : java.util.List.of("apparent-indoor", "apparent-outside", "apparent-future", "apparent-unselected")) {
				var response = mvc.perform(get("/dashboard/sources/" + id).session(session).header("HX-Request", Boolean.toString(hx)))
						.andExpect(status().isOk()).andExpect(header().string("Cache-Control", containsString("no-store")))
						.andExpect(header().string("Content-Security-Policy", containsString("script-src 'self'"))).andReturn();
				String html = response.getResponse().getContentAsString();
				var readings = (java.util.List<?>) response.getModelAndView().getModel().get("readings");
				var reading = (nl.tufa.poc.bme680.dashboard.infrastructure.web.LiveReadingView) readings.getFirst();
				assertEquals(!hx, html.contains("<html"));
				if (id.equals("apparent-unselected")) {
					assertNull(reading.apparentTemperature());
					assertFalse(html.contains("id=\"apparent-temperature\""));
				} else {
					assertTrue(html.contains("id=\"apparent-temperature\""));
					assertTrue(html.contains("steadman-indoor-v1"));
					assertTrue(html.contains("geen bewezen wetenschappelijke geldigheidsgrenzen"));
					assertEquals(id.equals("apparent-outside") ? "—" : "20,7", reading.apparentTemperature().value());
					assertEquals(id.equals("apparent-future") ? NOW.plusSeconds(5).toString()
							: id.equals("apparent-outside") ? NOW.minusSeconds(30).toString() : sensor.measuredAt().toString(), reading.measuredAt());
					assertEquals(id.equals("apparent-future"), reading.future());
					assertEquals(id.equals("apparent-indoor"), reading.stale());
					if (id.equals("apparent-outside")) assertTrue(html.contains("Buiten project-weergavebereik"));
				}
			}
		}
		assertEquals(sensorSnapshot, jdbc.queryForList("SELECT * FROM measurement WHERE device_id LIKE 'apparent-%' ORDER BY id"));
		for (int scenario = 0; scenario < 3; scenario++) {
			var time = scenario == 0 ? NOW.minusSeconds(1801) : scenario == 1 ? NOW.minusSeconds(600) : NOW.plusSeconds(5);
			weather.store((scenario == 1 ? nl.tufa.poc.bme680.dashboard.WeatherFixtures.row(time)
					: nl.tufa.poc.bme680.dashboard.WeatherFixtures.apparentRow(time)).observation());
			var weatherSnapshot = jdbc.queryForList("SELECT * FROM weather_observation ORDER BY id");
			for (boolean hx : new boolean[]{false, true}) {
				var response = mvc.perform(get("/dashboard/weather").session(session).header("HX-Request", Boolean.toString(hx)))
						.andExpect(status().isOk()).andExpect(header().string("Cache-Control", containsString("no-store"))).andReturn();
				var view = (nl.tufa.poc.bme680.dashboard.infrastructure.web.WeatherView) response.getModelAndView().getModel().get("weather");
				String html = response.getResponse().getContentAsString();
				assertEquals(scenario == 1 ? "—" : "-0,2", view.apparentTemperature().value());
				assertEquals(time.toString(), view.sourceMeasuredAt());
				assertTrue(html.contains("datetime=\"" + time + "\""));
				assertTrue(html.contains("steadman-bom-shade-v1"));
				assertTrue(html.contains("Buiten · schaduw · KNMI Rotterdam Airport"));
				assertTrue(html.contains("Geen zoncorrectie uit qg"));
				assertTrue(view.freshness().startsWith(scenario == 0 ? "Verouderde" : scenario == 1 ? "Recente" : "Klokafwijking"));
				if (scenario == 1) assertTrue(html.contains("Benodigde invoer ontbreekt")); // No fill from the older complete point.
			}
			assertEquals(weatherSnapshot, jdbc.queryForList("SELECT * FROM weather_observation ORDER BY id"));
		}
	}

	@Test
	void testWindIndicationsFullAndHxUseStoredSourceTimeAndDoNotFillFromOlderRows() throws Exception {
		var weather = context.getBean(nl.tufa.poc.bme680.weather.domain.port.WeatherRepository.class);
		var session = login("read-user");
		for (int scenario = 0; scenario < 3; scenario++) {
			var time = scenario == 0 ? NOW.minusSeconds(1801) : scenario == 1 ? NOW.minusSeconds(600) : NOW.plusSeconds(5);
			weather.store((scenario == 1 ? nl.tufa.poc.bme680.dashboard.WeatherFixtures.row(time)
					: nl.tufa.poc.bme680.dashboard.WeatherFixtures.windRow(time, "337.5", "5")).observation());
			var before = jdbc.queryForList("SELECT * FROM weather_observation ORDER BY id");
			for (boolean hx : new boolean[]{false, true}) {
				var response = mvc.perform(get("/dashboard").session(session).header("HX-Request", Boolean.toString(hx)))
						.andExpect(status().isOk()).andExpect(header().string("Cache-Control", containsString("no-store")))
						.andExpect(header().string("Content-Security-Policy", containsString("script-src 'self'"))).andReturn();
				String html = response.getResponse().getContentAsString();
				assertEquals(!hx, html.contains("<html"));
				assertTrue(html.contains("datetime=\"" + time + "\""));
				assertTrue(html.contains("href=\"/dashboard/weather/history?metric=ff\""));
				assertTrue(html.contains("href=\"/dashboard/weather/history?metric=dd\""));
				assertTrue(html.contains("Bron: KNMI"));
				assertTrue(html.contains(scenario == 0 ? "Verouderde" : scenario == 1 ? "0 bft" : "Klokafwijking"));
				assertEquals(scenario != 1, html.contains("Noordnoordwest"));
				assertEquals(scenario != 1, html.contains("Windkracht 3 Beaufort"));
				if (scenario == 1) assertTrue(html.contains(">Noord</span>"));
			}
			assertEquals(before, jdbc.queryForList("SELECT * FROM weather_observation ORDER BY id"));
		}
	}

	@Test
	@Timeout(180)
	void testUnifiedDashboardBrowserTilesLocalTimesAndRefreshWithAndWithoutJavascript() throws Exception {
		var measurements = context.getBean(nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.class);
		var sensor = new nl.tufa.poc.bme680.measurement.domain.model.Measurement("tile-sensor-a", "Woonkamer",
				NOW.minusSeconds(30), NOW, new java.math.BigDecimal("21"), new java.math.BigDecimal("50"),
				new java.math.BigDecimal("1018"), new java.math.BigDecimal("142"), new java.math.BigDecimal("3.31"),
				nl.tufa.poc.bme680.measurement.domain.model.AirProperties.builder().version(1).dewPoint(java.math.BigDecimal.TEN).build());
		measurements.store(sensor);
		measurements.store(sensor.toBuilder().deviceId("tile-sensor-b").stationName("Lange_sensornaam_voor_de_bovenverdieping")
				.measuredAt(Instant.parse("2026-10-25T00:30:00Z"))
				.gasResistance(new java.math.BigDecimal("99999999999999")).calculated(null).build());
		measurements.store(sensor.toBuilder().deviceId("tile-sensor-c").stationName("Sensor_bij_wintertijd")
				.measuredAt(Instant.parse("2026-10-25T01:30:00Z")).build());
		context.getBean(nl.tufa.poc.bme680.weather.domain.port.WeatherRepository.class)
				.store(nl.tufa.poc.bme680.dashboard.WeatherFixtures.windRow(NOW.minusSeconds(600), "0", "5").observation());
		snapshots.store(new RemehaSnapshot(SOURCE, reader.dashboard("""
				{"appliances":[{"applianceId":"fixture-a","houseName":"Verwarming","waterPressure":1.8,"operatingMode":"Heating",
				 "climateZones":[
				  {"climateZoneId":"zone-b","applianceId":"fixture-a","name":"Slaapkamer","roomTemperature":null,"setPoint":18,"activeComfortDemand":"none"},
				  {"climateZoneId":"zone-a","applianceId":"fixture-a","name":"Woonkamer","roomTemperature":21.2,"setPoint":21.5,"activeComfortDemand":"heating"}],
				 "hotWaterZones":[{"hotWaterZoneId":"water","applianceId":"fixture-a","name":"Boiler","dhwTemperature":54}]}]}
				""".getBytes(StandardCharsets.UTF_8), NOW.minusSeconds(1))));
		jdbc.update("UPDATE remeha_collection SET outcome='DISABLED' WHERE id=1");
		var expectedGroups = nl.tufa.poc.bme680.dashboard.infrastructure.web.DashboardTileView
				.remeha(context.getBean(ReadRemeha.class).current()).groups();
		assertEquals(1, expectedGroups.size(), "Synthetic overview snapshot must be available before browser navigation");
		assertEquals(3, expectedGroups.getFirst().subgroups().size());
		String base = "http://127.0.0.1:" + ((org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext) context)
				.getWebServer().getPort();
		try (var playwright = com.microsoft.playwright.Playwright.create(new com.microsoft.playwright.Playwright.CreateOptions()
				.setEnv(java.util.Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1", "DEBUG", "", "PWDEBUG", "0")));
				var browser = playwright.chromium().launch(new com.microsoft.playwright.BrowserType.LaunchOptions().setHeadless(true))) {
			for (String zone : java.util.List.of("Europe/Amsterdam", "America/New_York", "Pacific/Auckland", "nojs")) {
				boolean javascript = !zone.equals("nojs");
				try (var browserContext = browser.newContext(new com.microsoft.playwright.Browser.NewContextOptions()
						.setJavaScriptEnabled(javascript).setTimezoneId(javascript ? zone : "America/New_York"))) {
					var page = browserContext.newPage();
					page.navigate(base + "/dashboard");
					page.locator("#username").fill("read-user");
					page.locator("#password").fill(PASSWORD);
					browserButton(page, "Aanmelden").click();
					page.locator("#source-tile-sensor-a").waitFor();
					String initialState = page.evaluate("document.readyState").toString();
					int initialZones = page.locator("#remeha-section .dashboard-zone").count();
					page.waitForLoadState();
					var diagnosticDirectory = Path.of("target/ui-review/iaq180");
					java.nio.file.Files.createDirectories(diagnosticDirectory);
					java.nio.file.Files.writeString(diagnosticDirectory.resolve("initial-" + zone.replace('/', '-') + ".txt"),
							"stateBeforeLoad=" + initialState + "\nzonesBeforeLoad=" + initialZones
									+ "\nzonesAfterLoad=" + page.locator("#remeha-section .dashboard-zone").count() + "\n");
					var time = page.locator("#source-tile-sensor-a time");
					assertEquals(sensor.measuredAt().toString(), time.getAttribute("datetime"));
					assertEquals(8, page.locator("#source-tile-sensor-a .dashboard-tile").count());
					assertEquals(7, page.locator("#source-tile-sensor-b .dashboard-tile").count());
					assertEquals(7, page.locator("#weather-station .dashboard-tile").count());
					assertWindIndications(page);
					assertTrue(page.locator("#source-tile-sensor-a-apparent-temperature").innerText().contains("20,7"));
					assertTrue(page.locator("#weather-station-apparent-temperature").innerText().contains("-0,2"));
					assertEquals("/dashboard/weather#apparent-temperature",
							page.locator("#weather-station-apparent-temperature").getAttribute("href"));
					assertEquals(3, page.locator("#remeha-section .dashboard-zone").count());
					assertEquals(9, page.locator("#remeha-section .dashboard-tile").count());
					assertTrue(page.locator("#remeha-section .dashboard-warning").isVisible());
					if (javascript) {
						String expected = java.time.format.DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss")
								.withZone(java.time.ZoneId.of(zone)).format(sensor.measuredAt());
						page.waitForCondition(() -> time.innerText().equals(expected));
						for (String id : java.util.List.of("b", "c")) {
							var dst = page.locator("#source-tile-sensor-" + id + " time");
							String label = java.time.format.DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss")
									.withZone(java.time.ZoneId.of(zone)).format(Instant.parse(dst.getAttribute("datetime")));
							assertEquals(label, dst.innerText());
						}
						assertFalse(page.locator("#source-tile-sensor-a [data-time-fallback]").isVisible());
						var tile = page.locator("#weather-station-ff");
						tile.focus();
						tile.evaluate("element => element.dataset.beforeTileRefresh = 'true'");
						page.waitForResponse(response -> response.url().endsWith("/dashboard")
										&& response.request().headerValue("HX-Request") != null,
								() -> page.evaluate("htmx.trigger(document.querySelector('[data-live-view]'), 'dashboard-refresh')"));
						page.waitForCondition(() -> page.locator("[data-before-tile-refresh]").count() == 0
								&& "weather-station-ff".equals(page.evaluate("document.activeElement.id"))
								&& expected.equals(page.locator("#source-tile-sensor-a time").innerText()));
						assertEquals(sensor.measuredAt().toString(), page.locator("#source-tile-sensor-a time").getAttribute("datetime"));
					} else {
						assertTrue(page.locator("#source-tile-sensor-a [data-time-fallback]").isVisible());
						page.locator("#live-refresh").click();
						assertEquals(sensor.measuredAt().toString(), page.locator("#source-tile-sensor-a time").getAttribute("datetime"));
					}
					assertWindIndications(page);
					page.locator("#weather-station-ff").focus();
					page.keyboard().press("Tab");
					assertEquals("weather-station-dd", page.evaluate("document.activeElement.id"));
					page.keyboard().press("Enter");
					page.waitForURL("**/dashboard/weather/history?metric=dd**");
					page.navigate(base + "/dashboard");
					page.waitForLoadState();
					page.locator("#weather-station-ff").click();
					page.waitForURL("**/dashboard/weather/history?metric=ff**");
					page.navigate(base + "/dashboard");
					page.waitForLoadState();
					if (zone.equals("Europe/Amsterdam") || !javascript) dashboardScreenshots(page, javascript);
					page.locator("#source-tile-sensor-a-apparent-temperature").focus();
					assertEquals(true, page.locator("#source-tile-sensor-a-apparent-temperature").evaluate("element => element === document.activeElement"));
					page.keyboard().press("Enter");
					page.waitForURL("**/dashboard/sources/tile-sensor-a#apparent-temperature");
					page.locator("#apparent-temperature-heading").waitFor();
					assertEquals("20,7", page.locator("[data-reading=apparent-temperature]").innerText());
					assertEquals(sensor.measuredAt().toString(), page.locator("#apparent-temperature time").getAttribute("datetime"));
					page.navigate(base + "/dashboard");
					page.waitForLoadState();
					page.locator("#weather-station-apparent-temperature").click();
					page.waitForURL("**/dashboard/weather#apparent-temperature");
					page.locator("#apparent-temperature-heading").waitFor();
					assertEquals("-0,2", page.locator("[data-reading=apparent-temperature]").innerText());
					assertEquals(NOW.minusSeconds(600).toString(), page.locator("#apparent-temperature time").getAttribute("datetime"));
					page.navigate(base + "/dashboard");
					page.waitForLoadState();
					var navigation = new java.util.ArrayList<String>();
					page.onResponse(response -> {
						if (response.request().isNavigationRequest()) {
							navigation.add(response.status() + " " + java.net.URI.create(response.url()).getPath());
						}
					});
					String target = page.locator("#source-tile-sensor-a-temperature").getAttribute("href");
					assertEquals("/dashboard/sources/tile-sensor-a/history?metric=temperature", target);
					try {
						page.locator("#source-tile-sensor-a-temperature").click();
						page.waitForURL("**/dashboard/sources/tile-sensor-a/history?**");
					} catch (com.microsoft.playwright.PlaywrightException failure) {
						// Only synthetic navigation metadata; no DOM, cookies, headers or authentication material.
						var location = java.net.URI.create(page.url());
						var directory = Path.of("target/ui-review/iaq180");
						java.nio.file.Files.createDirectories(directory);
						String evidence = "zone=" + zone + "\npath=" + location.getPath()
								+ "\nfragment=" + location.getFragment() + "\nresponses=" + navigation + "\n";
						java.nio.file.Files.writeString(directory.resolve("navigation-" + zone.replace('/', '-') + ".txt"), evidence);
						throw new AssertionError("Synthetic tile navigation failed: " + evidence, failure);
					}
					assertTrue(page.url().contains("metric=temperature"));
				}
			}
		}
	}

	private void dashboardScreenshots(com.microsoft.playwright.Page page, boolean javascript) throws Exception {
		var directory = Path.of("target/ui-review/wind183");
		java.nio.file.Files.createDirectories(directory);
		for (int width : new int[]{1440, 768, 390, 320}) {
			page.setViewportSize(width, 900);
			assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= innerWidth"));
			assertEquals(true, page.locator(".dashboard-tile").evaluateAll(
					"tiles => tiles.every(tile => tile.scrollWidth <= tile.clientWidth)"));
			assertWindLayout(page);
			page.screenshot(new com.microsoft.playwright.Page.ScreenshotOptions().setFullPage(true).setPath(
					directory.resolve("overview-" + width + (javascript ? "-js.png" : "-nojs.png"))));
		}
		if (javascript) {
			// Equivalent reflow stress to 200% zoom at a 1440px CSS layout.
			page.setViewportSize(720, 450);
			page.locator("html").evaluate("element => element.style.fontSize = '200%'");
			assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= innerWidth"));
			assertWindLayout(page);
			page.screenshot(new com.microsoft.playwright.Page.ScreenshotOptions().setFullPage(true).setPath(
					directory.resolve("overview-text-zoom-200-js.png")));
			page.locator("html").evaluate("element => element.style.fontSize = ''");
		}
	}

	private void assertWindIndications(com.microsoft.playwright.Page page) {
		assertEquals(2, page.locator(".dashboard-wind-indication").count());
		assertEquals("3 bft", page.locator("#weather-station-ff .dashboard-wind-indication [aria-hidden]").innerText());
		assertEquals("N", page.locator("#weather-station-dd .dashboard-wind-indication [aria-hidden]").innerText());
		assertEquals(1, page.getByRole(com.microsoft.playwright.options.AriaRole.LINK,
				new com.microsoft.playwright.Page.GetByRoleOptions().setName(
						"Windkracht 3 Beaufort Windsnelheid 5 m/s Gemiddelde · maximaal 10 min").setExact(true)).count());
		assertEquals(1, page.getByRole(com.microsoft.playwright.options.AriaRole.LINK,
				new com.microsoft.playwright.Page.GetByRoleOptions().setName(
						"Noord Windrichting 0 °").setExact(true)).count());
		assertEquals(NOW.minusSeconds(600).toString(), page.locator("#weather-station time").getAttribute("datetime"));
	}

	private void assertWindLayout(com.microsoft.playwright.Page page) {
		assertEquals(true, page.locator(".dashboard-tile-heading").evaluateAll("""
				headings => headings.length === 2 && headings.every(heading => {
				  const icon = heading.querySelector('svg').getBoundingClientRect();
				  const badge = heading.querySelector('.dashboard-wind-indication').getBoundingClientRect();
				  const tile = heading.closest('a').getBoundingClientRect();
				  const label = heading.closest('a').querySelector('.dashboard-tile-label').getBoundingClientRect();
				  const separate = icon.right <= badge.left || icon.bottom <= badge.top;
				  return separate && badge.right < tile.right && badge.left > tile.left
				    && badge.top > tile.top && badge.bottom <= label.top;
				})
				"""));
	}

	private void browserLogin(com.microsoft.playwright.Page page, String target) {
		page.navigate(target);
		page.locator("#username").fill("read-user");
		page.locator("#password").fill(PASSWORD);
		browserButton(page, "Aanmelden").click();
		page.locator("#remeha-granularity").waitFor();
	}

	@Test
	void testHeatingAnalysisCompleteThirtyOneDaysNoHistoryPagePrefixAndGenerationIsolation() throws Exception {
		var start = NOW.minus(Duration.ofDays(31));
		jdbc.update("DELETE FROM remeha_dashboard_snapshot");
		snapshots.store(snapshot(start, "1.8"));
		String payload = new String(jdbc.queryForObject("SELECT payload FROM remeha_dashboard_snapshot", byte[].class), StandardCharsets.UTF_8);
		assertTrue(payload.contains("\"collectedAt\":\"" + start + "\""));
		jdbc.update("DELETE FROM remeha_dashboard_snapshot");
		var batch = new java.util.ArrayList<Object[]>();
		for (int i = 0; i <= 4464; i++) {
			var at = start.plusSeconds(i * 600L);
			byte[] bytes = payload.replace("\"collectedAt\":\"" + start + "\"", "\"collectedAt\":\"" + at + "\"")
					.getBytes(StandardCharsets.UTF_8);
			batch.add(new Object[]{SOURCE.getBytes(StandardCharsets.US_ASCII), at.getEpochSecond(), 0, bytes.length, bytes});
		}
		jdbc.batchUpdate("""
				INSERT INTO remeha_dashboard_snapshot
				(source_id,collected_second,collected_nano,encoding_version,payload_bytes,payload) VALUES (?,?,?,1,?,?)
				""", batch);
		var repository = context.getBean(nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository.class);
		var window = new nl.tufa.poc.bme680.heating.domain.model.AnalysisWindow(start, NOW);
		var unselected = repository.room(SOURCE, null, window);
		assertEquals(4465, unselected.snapshots());
		assertEquals(1, unselected.choices().size());
		String selection = unselected.choices().getFirst().key();
		var report = context.getBean(nl.tufa.poc.bme680.heating.application.ReadHeatingAnalysis.class)
				.read(window, SOURCE, selection, null);
		assertEquals(4465, report.room().overview().usablePoints());
		assertEquals(nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository.Status.EMPTY, report.energyReadStatus(),
				"No stored energy is EMPTY, not a timeout after decoding the full room series");
		assertEquals(300, report.room().overview().buckets().size());
		assertEquals(4465, report.room().overview().buckets().stream().mapToInt(b -> b.usable()).sum());
		assertEquals(372, report.cooling().size());
		assertTrue(report.cooling().stream().allMatch(rate -> rate.celsiusPerHour() != null));
		assertEquals(nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository.Status.EMPTY,
				repository.room("another-generation", selection, window).temperature().status());
		var result = mvc.perform(get("/dashboard/heating").session(login("read-user")).param("source", SOURCE)
				.param("selection", selection).param("from", start.toString()).param("to", NOW.toString()))
				.andExpect(status().isOk()).andExpect(header().string("Cache-Control", containsString("no-store"))).andReturn();
		String html = result.getResponse().getContentAsString();
		assertTrue(html.contains("Verbruik per graaduur"));
		assertFalse(html.contains("credentialgeneratie"));
		assertFalse(html.contains("gelezen snapshots"));
		assertTrue(html.contains("0,0 · stabiel"));
		assertTrue(result.getResponse().getContentAsByteArray().length <= 1024 * 1024);
		assertEquals(4465, jdbc.queryForObject("SELECT COUNT(*) FROM remeha_dashboard_snapshot", Integer.class));
	}

	@Test
	void testHeatingAnalysisRefusesWholeOversizedSourceButRetainsIndependentWeather() {
		jdbc.update("DELETE FROM remeha_dashboard_snapshot");
		var batch = new java.util.ArrayList<Object[]>();
		for (int i = 0; i <= 8192; i++) {
			batch.add(new Object[]{SOURCE.getBytes(StandardCharsets.US_ASCII), NOW.minusSeconds(i).getEpochSecond()});
		}
		jdbc.batchUpdate("""
				INSERT INTO remeha_dashboard_snapshot
				(source_id,collected_second,collected_nano,encoding_version,payload_bytes,payload) VALUES (?,?,0,1,2,'{}')
				""", batch);
		context.getBean(nl.tufa.poc.bme680.weather.domain.port.WeatherRepository.class)
				.store(nl.tufa.poc.bme680.dashboard.WeatherFixtures.apparentRow(NOW.minusSeconds(600)).observation());
		var window = new nl.tufa.poc.bme680.heating.domain.model.AnalysisWindow(NOW.minus(Duration.ofDays(1)), NOW);
		var report = context.getBean(nl.tufa.poc.bme680.heating.application.ReadHeatingAnalysis.class).read(window, SOURCE, null, null);
		assertEquals(nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository.Status.ROW_LIMIT, report.room().status());
		assertEquals(0, report.room().overview().sourcePoints());
		assertEquals(1, report.outdoor().overview().usablePoints());
		assertTrue(report.cooling().stream().allMatch(rate -> rate.celsiusPerHour() == null));
	}

	@Test
	void testHeatingProjectionQueryBudgetAndSeparateSensorOnExactUtcTimes() {
		jdbc.update("DELETE FROM measurement WHERE device_id='heating-fixture'");
		jdbc.update("""
				INSERT INTO measurement (device_id,station_name,measured_at,received_at,
				temperature,humidity,air_pressure,gas_resistance,battery_voltage)
				VALUES ('heating-fixture','fixture','2026-12-30 11:50:00','2026-12-30 11:50:01',17.125,50,1013,10,4)
				""");
		var counted = new HeatingCountingJdbc(jdbc.getDataSource());
		var repository = new nl.tufa.poc.bme680.remeha.infrastructure.persistence.JdbcHeatingAnalysisRepository(counted,
				new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()));
		var window = new nl.tufa.poc.bme680.heating.domain.model.AnalysisWindow(NOW.minusSeconds(7200), NOW);
		assertEquals(SOURCE, repository.defaultSource());
		assertEquals(2, repository.room(SOURCE, null, window).snapshots());
		repository.outdoor(window);
		var sensor = repository.sensor("heating-fixture", window);
		assertEquals(5, counted.queries);
		assertEquals(NOW.minusSeconds(600), sensor.points().getFirst().at());
		assertEquals(0, new java.math.BigDecimal("17.125").compareTo(sensor.points().getFirst().celsius()));
		var clipped = new nl.tufa.poc.bme680.heating.domain.model.AnalysisWindow(NOW.minusSeconds(600).plusNanos(1), NOW);
		assertEquals(0, repository.sensor("heating-fixture", clipped).points().size());
		jdbc.update("DELETE FROM measurement WHERE device_id='heating-fixture'");
	}

	@Test
	void testHeatingFriendlyNamesNeverExposeIdentifiersAndBadDatesKeepRoomChoices() throws Exception {
		jdbc.update("DELETE FROM remeha_dashboard_snapshot");
		snapshots.store(new RemehaSnapshot(SOURCE, reader.dashboard("""
				{"appliances":[
				 {"applianceId":"11111111-1111-4111-8111-111111111111","houseName":"Thuis","climateZones":[
				  {"applianceId":"11111111-1111-4111-8111-111111111111","climateZoneId":"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa","name":"Woonkamer","roomTemperature":21}]},
				 {"applianceId":"22222222-2222-4222-8222-222222222222","houseName":"Thuis","climateZones":[
				  {"applianceId":"22222222-2222-4222-8222-222222222222","climateZoneId":"bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb","name":"Woonkamer","roomTemperature":20}]},
				 {"applianceId":"33333333-3333-4333-8333-333333333333","houseName":"33333333-3333-4333-8333-333333333333","climateZones":[
				  {"applianceId":"33333333-3333-4333-8333-333333333333","climateZoneId":"cccccccc-cccc-4ccc-8ccc-cccccccccccc","name":"cccccccc-cccc-4ccc-8ccc-cccccccccccc","roomTemperature":19}]}
				]}
				""".getBytes(StandardCharsets.UTF_8), NOW.minusSeconds(600))));
		for (String sensor : java.util.List.of("heating-unnamed-a", "heating-unnamed-b")) {
			jdbc.update("""
					INSERT INTO measurement (device_id,station_name,measured_at,received_at,
					temperature,humidity,air_pressure,gas_resistance,battery_voltage)
					VALUES (?,'dddddddd-dddd-4ddd-8ddd-dddddddddddd','2026-12-30 11:50:00','2026-12-30 11:50:01',18,50,1013,10,4)
					""", sensor);
		}
		var repository = context.getBean(nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository.class);
		var window = new nl.tufa.poc.bme680.heating.domain.model.AnalysisWindow(NOW.minusSeconds(7200), NOW);
		var choices = repository.room(SOURCE, null, window).choices();
		assertEquals(3, choices.size());
		assertEquals(3, choices.stream().map(nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository.Choice::label).distinct().count());
		assertTrue(choices.stream().anyMatch(choice -> choice.label().equals("Naamloze ruimte")));
		assertEquals(2, repository.catalog().sensors().stream().filter(choice -> choice.label().startsWith("Naamloze sensor")).count());
		var session = login("read-user");
		String selection = choices.stream().filter(choice -> choice.label().startsWith("Thuis")).findFirst().orElseThrow().key();
		var result = mvc.perform(get("/dashboard/heating").session(session).param("source", SOURCE).param("selection", selection)
				.param("from", "bad").param("to", NOW.toString())).andExpect(status().isBadRequest()).andReturn();
		var options = (nl.tufa.poc.bme680.heating.application.ReadHeatingAnalysis.Options) result.getModelAndView().getModel().get("options");
		assertTrue(options.roomKnown(selection));
		assertTrue(result.getResponse().getContentAsString().contains("Thuis — Woonkamer"));
		assertFalse(result.getResponse().getContentAsString().contains("Gekozen zone niet beschikbaar"));
		var ambiguous = mvc.perform(get("/dashboard/heating").session(session).param("source", SOURCE).param("selection", selection)
				.param("from", "2026-10-25T02:30").param("to", "2026-10-25T03:30"))
				.andExpect(status().isBadRequest()).andReturn();
		assertTrue(ambiguous.getResponse().getContentAsString().contains("de eerste keer"));
		var local = mvc.perform(get("/dashboard/heating").session(session).param("source", SOURCE).param("selection", selection)
				.param("from", "2026-10-25T02:30").param("fromOffset", "+02:00").param("to", "2026-10-25T03:30"))
				.andExpect(status().isOk()).andReturn();
		assertTrue(local.getResponse().getContentAsString().contains("zomertijd"));
		var counted = new HeatingCountingJdbc(jdbc.getDataSource());
		var bounded = new nl.tufa.poc.bme680.heating.application.ReadHeatingAnalysis(
				new nl.tufa.poc.bme680.remeha.infrastructure.persistence.JdbcHeatingAnalysisRepository(counted,
						new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource())));
		assertTrue(bounded.options(SOURCE).roomKnown(selection));
		assertEquals(4, counted.queries);
	}

	@Test
	void testHeatingAnalysisReadOnlySessionFiltersAndBrowserWithoutJavascript() throws Exception {
		jdbc.update("DELETE FROM remeha_dashboard_snapshot");
		var weather = context.getBean(nl.tufa.poc.bme680.weather.domain.port.WeatherRepository.class);
		for (int i = 0; i <= 12; i++) {
			var at = NOW.minusSeconds(i * 600L);
			snapshots.store(snapshot(at, "1.8"));
			var observation = nl.tufa.poc.bme680.dashboard.WeatherFixtures.apparentRow(at).observation();
			if (i == 3) {
				var values = new java.util.EnumMap<>(observation.values());
				values.put(nl.tufa.poc.bme680.weather.domain.model.WeatherParameter.ta,
						new nl.tufa.poc.bme680.weather.domain.model.WeatherValue(null,
								nl.tufa.poc.bme680.weather.domain.model.WeatherValue.Status.NULL_VALUE));
				observation = new nl.tufa.poc.bme680.weather.domain.model.WeatherObservation(
						observation.stationId(), at, observation.receivedAt(), values);
			}
			weather.store(observation);
			jdbc.update("""
					INSERT INTO measurement (device_id,station_name,measured_at,received_at,
					temperature,humidity,air_pressure,gas_resistance,battery_voltage)
					VALUES ('heating-fixture','Hal',?,?,17.125,50,1013,10,4)
					""", java.time.LocalDateTime.ofInstant(at, ZoneOffset.UTC), java.time.LocalDateTime.ofInstant(at.plusSeconds(1), ZoneOffset.UTC));
		}
		var repository = context.getBean(nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository.class);
		var window = new nl.tufa.poc.bme680.heating.domain.model.AnalysisWindow(NOW.minusSeconds(7200), NOW);
		String selection = repository.room(SOURCE, null, window).choices().getFirst().key();
		String initialEnergy = """
				[{"timeStamp":"2026-12-30T10:00:00Z","heatingEnergyConsumed":1},
				{"timeStamp":"2026-12-30T11:00:00Z","heatingEnergyConsumed":1}]
				""";
		storeEnergyData(NOW.minusSeconds(3600), Granularity.MONTHLY,
				"[{\"timeStamp\":\"2026-12-29T00:00:00Z\",\"heatingEnergyConsumed\":999}]");
		storeEnergyData(NOW.minusSeconds(3000), Granularity.DAILY, initialEnergy);
		storeEnergyData(NOW, Granularity.DAILY, initialEnergy.replace("Consumed\":1", "Consumed\":6"));
		// Readable design fixtures; provider-escaping regression fixtures remain in their own tests.
		jdbc.update("DELETE FROM remeha_dashboard_snapshot");
		for (int i = 0; i <= 12; i++) {
			var at = NOW.minusSeconds(i * 600L);
			snapshots.store(new RemehaSnapshot(SOURCE, reader.dashboard("""
					{"appliances":[{"applianceId":"fixture-a","houseName":"Thuis",
					"climateZones":[{"applianceId":"fixture-a","climateZoneId":"zone-a","name":"Woonkamer","roomTemperature":21.25}]}]}
					""".getBytes(StandardCharsets.UTF_8), at)));
		}
		var countedEnergy = new HeatingCountingJdbc(jdbc.getDataSource());
		var energyRepository = new nl.tufa.poc.bme680.remeha.infrastructure.persistence.JdbcHeatingAnalysisRepository(countedEnergy,
				new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()));
		var energyReport = new nl.tufa.poc.bme680.heating.application.ReadHeatingAnalysis(energyRepository)
				.read(window, null, selection, "heating-fixture").energy().total();
		assertEquals(7, countedEnergy.queries);
		assertEquals(1, energyReport.matchedPeriods());
		assertEquals(1, energyReport.missingTemperature());
		assertEquals(0, new java.math.BigDecimal("6").compareTo(energyReport.kwh()));
		assertEquals(0, new java.math.BigDecimal("16.25").compareTo(energyReport.degreeHours()));
		assertEquals(0.3692307692307692, energyReport.kwhPerDegreeHour().doubleValue(), 1e-14);
		assertEquals(2L, jdbc.queryForObject("SELECT MIN(revision) FROM remeha_energy_period WHERE granularity='DAILY'", Long.class));
		String query = "?source=" + SOURCE + "&selection=" + selection + "&sensor=heating-fixture&from=" + window.from() + "&to=" + NOW;
		mvc.perform(get("/dashboard/heating" + query)).andExpect(status().isFound())
				.andExpect(header().string("Location", containsString("next=")));
		mvc.perform(get("/dashboard/heating").session(login("read-sensor"))).andExpect(status().isForbidden());
		var session = login("read-user");
		mvc.perform(get("/dashboard/heating").session(session).param("from", "bad").param("selection", selection))
				.andExpect(status().isBadRequest()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
						.string(containsString("Controleer je selectie")));
		mvc.perform(get("/dashboard/heating").session(session).param("source", SOURCE).param("selection", selection).param("preset", "31d"))
				.andExpect(status().isFound()).andExpect(header().string("Location", containsString("from=")));
		String base = "http://127.0.0.1:" + ((org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext) context)
				.getWebServer().getPort();
		var directory = Path.of("target/ui-review/heating182");
		java.nio.file.Files.createDirectories(directory);
		try (var playwright = com.microsoft.playwright.Playwright.create(new com.microsoft.playwright.Playwright.CreateOptions()
				.setEnv(java.util.Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1", "DEBUG", "", "PWDEBUG", "0")));
				var browser = playwright.chromium().launch(new com.microsoft.playwright.BrowserType.LaunchOptions().setHeadless(true))) {
			for (boolean javascript : new boolean[]{true, false}) {
				try (var browserContext = browser.newContext(new com.microsoft.playwright.Browser.NewContextOptions().setJavaScriptEnabled(javascript))) {
					var page = browserContext.newPage();
					page.navigate(base + "/dashboard/heating" + query);
					page.locator("#username").fill("read-user");
					page.locator("#password").fill(PASSWORD);
					browserButton(page, "Aanmelden").click();
					page.locator("#heating-selection").waitFor();
					assertEquals(selection, page.locator("#heating-selection").inputValue());
					assertEquals(13, page.locator("#heating-room-table tbody tr").count());
					assertEquals(13, page.locator("#heating-outdoor-table tbody tr").count());
					assertEquals(13, page.locator("#heating-extra-table tbody tr").count());
					assertEquals(12, page.locator("[aria-labelledby='heating-outdoor-title'] .chart-point").count());
					assertEquals(2, page.locator("[aria-labelledby='heating-outdoor-title'] .chart-line").count());
					assertEquals("heating-fixture", page.locator("#heating-sensor").inputValue());
					assertTrue(page.locator("#heating-energy").innerText().contains("1 van 2 uur gebruikt"));
					assertTrue(page.locator("#heating-energy").innerText().contains("6,00"));
					assertTrue(page.locator("#heating-energy").innerText().contains("0,369"));
					assertTrue(page.locator("#heating-selection option:checked").innerText().contains("Thuis — Woonkamer"));
					assertEquals("Hal", page.locator("#heating-sensor option:checked").innerText());
					assertFalse(page.locator("body").innerText().contains(SOURCE));
					assertFalse(page.locator("body").innerText().contains("heating-fixture"));
					assertFalse(page.locator("body").innerText().contains("Door de eigenaar"));
					assertFalse(page.locator("body").innerText().contains("repeatable"));
					assertFalse(page.locator("body").innerText().contains("DAILY"));
					assertEquals("datetime-local", page.locator("#heating-from").getAttribute("type"));
					assertTrue(page.locator("#heating-period").innerText().contains("11:00"));
					assertTrue(page.locator("#heating-period").innerText().contains("13:00"));
					assertEquals(2, page.locator("#heating-energy-table tbody tr").count());
					assertEquals(2, page.locator("#heating-energy-index-table tbody tr").count());
					assertEquals(true, page.locator("[id]").evaluateAll("elements => new Set(elements.map(e => e.id)).size === elements.length"));
					for (int width : new int[]{320, 1440}) {
						page.setViewportSize(width, 900);
						page.screenshot(new com.microsoft.playwright.Page.ScreenshotOptions().setFullPage(true)
								.setPath(directory.resolve("overview-" + width + (javascript ? "-js.png" : "-nojs.png"))));
					}
					var summary = page.locator("section[aria-labelledby='heating-room-heading'] details summary");
					summary.focus();
					page.keyboard().press("Enter");
					assertTrue(page.locator("#heating-room-table").isVisible());
					for (int width : new int[]{320, 390, 768, 1440}) {
						page.setViewportSize(width, 900);
						assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= innerWidth"));
						assertEquals(true, page.locator(".heating-chart").evaluateAll(
								"charts => charts.every(chart => chart.getBoundingClientRect().width <= chart.parentElement.getBoundingClientRect().width)"));
						assertEquals(true, page.locator(".heating-time-axis").evaluateAll(
								"axes => axes.every(axis => axis.scrollWidth <= axis.clientWidth)"));
						assertEquals(true, page.locator("h1").evaluate("element => element.getBoundingClientRect().height < 50"));
						page.screenshot(new com.microsoft.playwright.Page.ScreenshotOptions().setFullPage(true)
								.setPath(directory.resolve("analysis-" + width + (javascript ? "-js.png" : "-nojs.png"))));
					}
					page.setViewportSize(720, 450);
					page.locator("html").evaluate("element => element.style.fontSize = '200%'");
					assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= innerWidth"));
					browserButton(page, "Analyse tonen").click();
					page.waitForLoadState();
					assertEquals(selection, page.locator("#heating-selection").inputValue());
					page.locator("#heating-custom-period > summary").click();
					page.locator("#heating-from").fill("2026-12-30T11:00");
					page.locator("#heating-to").fill("2026-12-30T12:00");
					browserButton(page, "Analyse tonen").click();
					page.waitForLoadState();
					assertTrue(page.locator("#heating-energy").innerText().contains("1 van 1 uur gebruikt"));
					browserButton(page, "7 dagen").click();
					page.waitForLoadState();
					assertEquals(selection, page.locator("#heating-selection").inputValue());
					assertEquals("heating-fixture", page.locator("#heating-sensor").inputValue());
					assertTrue(page.locator("#heating-energy").innerText().contains("1 van 168 uur gebruikt"));
				}
			}
		}
		assertEquals(13, jdbc.queryForObject("SELECT COUNT(*) FROM remeha_dashboard_snapshot", Integer.class));
	}

	private com.microsoft.playwright.Locator browserButton(com.microsoft.playwright.Page page, String name) {
		return page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
				new com.microsoft.playwright.Page.GetByRoleOptions().setName(name).setExact(true));
	}

	private static final class HeatingCountingJdbc extends JdbcTemplate {
		private int queries;
		private HeatingCountingJdbc(javax.sql.DataSource dataSource) { super(dataSource); }
		@Override
		public <T> java.util.List<T> query(String sql, org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
			queries++;
			return super.query(sql, mapper, args);
		}
		@Override
		public void query(String sql, org.springframework.jdbc.core.RowCallbackHandler callback, Object... args) {
			queries++;
			super.query(sql, callback, args);
		}
		@Override
		public <T> T queryForObject(String sql, Class<T> type) {
			queries++;
			return super.queryForObject(sql, type);
		}
	}

	private void energyScreenshots(com.microsoft.playwright.Page page, String name, boolean javascript) throws Exception {
		var directory = Path.of("target/ui-review/remeha169");
		java.nio.file.Files.createDirectories(directory);
		for (int width : new int[]{1440, 390, 320}) {
			page.setViewportSize(width, 900);
			assertEquals(true, page.evaluate("document.documentElement.scrollWidth <= innerWidth"));
			assertEquals(true, page.locator("#remeha-energy-table").evaluate("element => element.scrollWidth <= element.clientWidth"));
			assertEquals(true, page.locator("#remeha-energy-chart").evaluate("element => element.getBoundingClientRect().width >= 800"));
			assertNull(page.locator("#remeha-energy-chart").getAttribute("style"));
			assertEquals(true, page.locator("#remeha-energy-chart").evaluate("""
					chart => {
					  const labels = [...chart.querySelectorAll('.remeha-energy-period-label')].map(label => label.getBBox());
					  return labels.every((box, i) => i === 0 || labels[i - 1].x + labels[i - 1].width + 4 <= box.x);
					}
					"""), "Provider timestamp labels must not overlap");
			page.screenshot(new com.microsoft.playwright.Page.ScreenshotOptions().setFullPage(true).setPath(
					directory.resolve(name + "-" + width + (javascript ? "-js.png" : "-nojs.png"))));
		}
	}

	private void storeEnergy(Instant at, String value) {
		storeEnergyData(at, Granularity.DAILY, "[{\"timeStamp\":\"2026-12-29T00:00:00Z\","
				+ "\"heatingEnergyConsumed\":" + value + ",\"hotWaterEnergyConsumed\":null}]");
	}

	private void storeEnergyData(Instant at, Granularity granularity, String data) {
		var store = context.getBean(RemehaCollectionStore.class);
		var request = RemehaEnergyRequest.recent(SOURCE, "fixture-a", granularity, NOW);
		var response = reader.energy(("{\"data\":" + data + "}").getBytes(StandardCharsets.UTF_8));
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
