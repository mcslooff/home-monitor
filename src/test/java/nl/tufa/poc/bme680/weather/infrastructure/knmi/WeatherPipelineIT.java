package nl.tufa.poc.bme680.weather.infrastructure.knmi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.context.support.StandardServletEnvironment;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import nl.tufa.poc.bme680.App;
import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.DatabaseFixtureExtension;
import nl.tufa.poc.bme680.dashboard.application.ReadWeather;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.WeatherHistoryView;
import nl.tufa.poc.bme680.identity.application.UserAdministrationService;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository;
import nl.tufa.poc.bme680.weather.application.WeatherImporter;
import nl.tufa.poc.bme680.weather.application.WeatherImporter.Outcome;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.port.WeatherImportControl;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository;

/** Real loopback HTTP/parser/store/UI chain; no live provider, production key or broker publishing. */
@Timeout(120)
@Execution(ExecutionMode.SAME_THREAD)
@ExtendWith(DatabaseFixtureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WeatherPipelineIT {
	private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
	private final String prefix = "weather86" + UUID.randomUUID().toString().replace("-", "");
	private final JsonMapper json = JsonMapper.builder().build();
	private final Map<String, Object> evidence = new LinkedHashMap<>();
	private final AtomicInteger calls = new AtomicInteger();
	private final MutableClock clock = new MutableClock();
	@TempDir
	Path directory;
	private DatabaseFixture database;
	private ConfigurableApplicationContext context;
	private JdbcTemplate jdbc;
	private MockMvc mvc;
	private MockHttpSession session;
	private HttpServer server;
	private KnmiEdrClient client;
	private WeatherImporter importer;
	private WeatherRepository weather;
	private WeatherImportControl control;
	private volatile byte[] response;
	private volatile CountDownLatch entered;
	private volatile CountDownLatch release;

	@BeforeAll
	void start(DatabaseFixture fixture) throws Exception {
		assertTrue(fixture.isDisposable(), "This chain test requires a disposable database, never an external store");
		database = fixture;
		int mqttPort;
		try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			mqttPort = socket.getLocalPort();
		}
		var environment = new StandardServletEnvironment();
		environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
		environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
		int port = mqttPort;
		context = new SpringApplicationBuilder(App.class).web(WebApplicationType.SERVLET).environment(environment)
				.initializers(app -> TestPropertyValues.of(database.springProperties()).and(
						"server.address=127.0.0.1", "server.port=0",
						"mqtt.broker.host=127.0.0.1", "mqtt.broker.port=" + port,
						"mqtt.consumer.enabled=false", "mqtt.producer.enabled=false",
						"camel.component.paho.broker-url=tcp://127.0.0.1:" + port,
						"weather.knmi.enabled=false", "weather.knmi.import-enabled=false", "weather.knmi.api-key-file=",
						"BOOTSTRAP_ADMIN_USERNAME=" + prefix + "admin", "BOOTSTRAP_ADMIN_PASSWORD=fixture-only-password",
						"spring.jpa.properties.hibernate.generate_statistics=true").applyTo(app))
				.run("--spring.config.location=classpath:/application.yml", "--spring.config.import=",
						"--spring.config.additional-location=");
		jdbc = new JdbcTemplate(database.dataSource());
		weather = context.getBean(WeatherRepository.class);
		control = context.getBean(WeatherImportControl.class);
		mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context).apply(springSecurity()).build();
		context.getBean(UserAdministrationService.class).create(prefix + "viewer", "fixture-only-password", true, Set.of(Role.USER));
		session = new MockHttpSession();
		session = (MockHttpSession) mvc.perform(post("/dashboard/login").session(session).with(request -> {
			request.setRequestedSessionId(session.getId());
			request.setRequestedSessionIdValid(true);
			return request;
		}).with(csrf())
				.param("username", prefix + "viewer").param("password", "fixture-only-password"))
				.andExpect(status().is3xxRedirection()).andReturn().getRequest().getSession(false);
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/observations", exchange -> {
			calls.incrementAndGet();
			entered.countDown();
			try {
				CountDownLatch gate = release;
				if (gate != null && !gate.await(30, TimeUnit.SECONDS)) {
					return;
				}
				byte[] body = response;
				exchange.getResponseHeaders().set("Content-Type", "application/prs.coverage+json");
				exchange.sendResponseHeaders(200, body.length);
				exchange.getResponseBody().write(body);
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
			} finally {
				exchange.close();
			}
		});
		server.start();
		evidence.put("base_commit", System.getProperty("verification.commit", "unrecorded"));
		evidence.put("fixture", "weather/rotterdam-synthetic.json");
	}

	@BeforeEach
	void reset() throws Exception {
		jdbc.update("DELETE FROM weather_conflict");
		jdbc.update("DELETE FROM weather_observation");
		jdbc.update("UPDATE weather_import_control SET checkpoint='{}',next_attempt_at=NULL,lease_owner=NULL,lease_until=NULL WHERE id=1");
		clock.now = START;
		calls.set(0);
		entered = new CountDownLatch(1);
		release = null;
		response = KnmiCoverageReaderTest.fixture();
		Path key = directory.resolve("fixture-key");
		Files.writeString(key, "fixture-only-key");
		client = new KnmiEdrClient(true, key, clock,
				HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build(),
				URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/observations"), Duration.ofSeconds(45),
				() -> Duration.between(START, clock.instant()).toNanos());
		importer = new WeatherImporter(client, weather, control, clock);
		assertTrue(control.claim(START).isEmpty());
		clock.advance(1395); // Latest eligible sample is 00:20, all three fixture points are after activation.
	}

	@AfterEach
	void closeClient() {
		if (release != null) {
			release.countDown();
		}
		if (client != null) {
			client.close();
		}
	}

	@AfterAll
	void close() {
		try {
			if (server != null) {
				server.stop(0);
			}
			if (context != null) {
				context.close();
			}
		} finally {
			if (database != null) {
				database.close();
			}
		}
	}

	@Test
	void testLoopbackResponseThroughImportPrecisionReplaySupplementConflictAndRenderedHistory() throws Exception {
		assertEquals(Outcome.IMPORTED, importer.runOnce());
		assertEquals(3, rows());
		assertEquals(new BigDecimal("10.123456789012345"), weather.find(START).orElseThrow().observation()
				.values().get(WeatherParameter.ta).number());
		assertEquals(BigDecimal.ZERO, weather.find(START).orElseThrow().observation().values().get(WeatherParameter.R1H).number());
		assertEquals(new BigDecimal("1000"), weather.find(START).orElseThrow().observation().values().get(WeatherParameter.p0).number());
		assertEquals(new BigDecimal("999"), weather.find(START).orElseThrow().observation().values().get(WeatherParameter.pp).number());
		String before = history("ta").getResponse().getContentAsString();
		assertTrue(before.contains("10.12 °C"));
		assertTrue(before.contains("Niet beschikbaar — NULL"));
		clock.advance(600);
		assertEquals(Outcome.IMPORTED, importer.runOnce());
		assertEquals(3, rows());
		var supplemented = (ObjectNode) json.readTree(KnmiCoverageReaderTest.fixture());
		((ObjectNode) supplemented.at("/coverages/0/ranges/ta")).putArray("values")
				.add(new BigDecimal("10.123456789012345")).add(new BigDecimal("11.5")).add(12);
		response = json.writeValueAsBytes(supplemented);
		clock.advance(600);
		assertEquals(Outcome.IMPORTED, importer.runOnce());
		var stored = weather.find(START.plusSeconds(600)).orElseThrow();
		assertEquals(new BigDecimal("11.5"), stored.observation().values().get(WeatherParameter.ta).number());
		assertEquals(START.plusSeconds(1395), stored.observation().receivedAt());
		assertEquals(clock.instant(), stored.fieldReceivedAt().get(WeatherParameter.ta));
		assertNotNull(stored.lastSupplementedAt());
		var page = history("ta");
		String after = page.getResponse().getContentAsString();
		assertTrue(after.contains("11.50 °C"));
		assertFalse(after.contains("Niet beschikbaar — NULL"));
		((ObjectNode) supplemented.at("/coverages/0/ranges/ta")).putArray("values").add(99).add(new BigDecimal("11.5")).add(12);
		response = json.writeValueAsBytes(supplemented);
		for (int replay = 0; replay < 2; replay++) {
			clock.advance(600);
			assertEquals(Outcome.IMPORTED, importer.runOnce());
		}
		assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM weather_conflict", Integer.class));
		assertEquals(new BigDecimal("10.123456789012345"), weather.find(START).orElseThrow().observation()
				.values().get(WeatherParameter.ta).number());
		var rain = (WeatherHistoryView) history("R1H").getModelAndView().getModel().get("history");
		assertEquals(List.of("0.00 mm", "1.20 mm", "1.30 mm"), rain.rows().stream().map(WeatherHistoryView.Row::value).toList());
		String types = history("pwc").getResponse().getContentAsString();
		assertTrue(types.contains("Onbekend neerslagtype (code 999)"));
		assertFalse(types.contains("<svg"));
		var current = mvc.perform(get("/dashboard/weather").session(session)).andExpect(status().isOk()).andReturn();
		assertTrue(current.getResponse().getContentAsString().contains("12.00 °C"));
		assertFalse(current.getResponse().getContentAsString().contains("fixture-only-key"));
		assertTrue(current.getResponse().getHeader("Cache-Control").contains("no-store"));
		assertEquals(5, calls.get());
		assertEquals(3, rows());
		evidence.put("pipeline_http_requests", calls.get());
		evidence.put("pipeline_stored_points", rows());
		evidence.put("current_html_bytes", current.getResponse().getContentAsByteArray().length);
		evidence.put("history_html_bytes", page.getResponse().getContentAsByteArray().length);
		writeEvidence();
	}

	@Test
	void testWaitingWeatherHttpDoesNotHoldSensorTransactionOrDashboardReadsAndQueriesStayBounded() throws Exception {
		release = new CountDownLatch(1);
		var measurements = context.getBean(MeasurementRepository.class);
		var sensor = new Measurement(prefix + "sensor", "pipeline-sensor", START, START.plusSeconds(1),
				new BigDecimal("20"), new BigDecimal("50"), new BigDecimal("1013.25"),
				new BigDecimal("12"), new BigDecimal("3.3"));
		try (var executor = Executors.newFixedThreadPool(3)) {
			var importing = executor.submit(importer::runOnce);
			try {
				assertTrue(entered.await(20, TimeUnit.SECONDS));
				var sensorWrite = executor.submit(() -> measurements.store(sensor));
				var dashboardRead = executor.submit(() -> mvc.perform(get("/dashboard").session(session))
						.andExpect(status().isOk()).andReturn().getResponse().getStatus());
				assertEquals(MeasurementRepository.StoreResult.STORED, sensorWrite.get(20, TimeUnit.SECONDS));
				assertEquals(200, dashboardRead.get(20, TimeUnit.SECONDS));
				assertFalse(importing.isDone());
			} finally {
				release.countDown();
			}
			assertEquals(Outcome.IMPORTED, importing.get(30, TimeUnit.SECONDS));
		}
		assertEquals(1, calls.get());
		assertEquals(MeasurementRepository.StoreResult.DUPLICATE, measurements.store(sensor));
		assertEquals(MeasurementRepository.StoreResult.CONFLICT,
				measurements.store(sensor.toBuilder().temperature(new BigDecimal("21")).build()));
		var persisted = measurements.find(sensor.deviceId(), START).orElseThrow();
		assertTrue(sensor.hasSameReadings(persisted));
		assertEquals(sensor.measuredAt(), persisted.measuredAt());
		assertEquals(sensor.receivedAt(), persisted.receivedAt());
		assertEquals(1, jdbc.queryForObject("SELECT calculation_version FROM measurement WHERE device_id=?", Integer.class, sensor.deviceId()));
		assertNotNull(jdbc.queryForObject("SELECT dew_point_temperature FROM measurement WHERE device_id=?", BigDecimal.class, sensor.deviceId()));
		var source = mvc.perform(get("/dashboard/sources/" + sensor.deviceId()).session(session)).andExpect(status().isOk()).andReturn();
		assertTrue(source.getResponse().getContentAsString().contains("Berekende luchtwaarden"));
		assertFalse(source.getResponse().getContentAsString().contains("Nog niet berekend"));
		Statistics statistics = context.getBean(EntityManagerFactory.class).unwrap(SessionFactory.class).getStatistics();
		var reads = context.getBean(ReadWeather.class);
		statistics.clear();
		assertNotNull(reads.current().observation());
		assertEquals(2, statistics.getPrepareStatementCount());
		statistics.clear();
		assertEquals(3, reads.history("ta", START.toString(), START.plusSeconds(1800).toString(), null).observations().size());
		assertEquals(1, statistics.getPrepareStatementCount());
		evidence.put("sensor_commit_and_dashboard_read_completed_before_weather_response", true);
		evidence.put("weather_current_sql_statements", 2);
		evidence.put("weather_history_sql_statements", 1);
		writeEvidence();
	}

	private org.springframework.test.web.servlet.MvcResult history(String metric) throws Exception {
		return mvc.perform(get("/dashboard/weather/history").session(session).param("metric", metric)
				.param("from", START.toString()).param("to", START.plusSeconds(1800).toString()))
				.andExpect(status().isOk()).andReturn();
	}

	private int rows() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM weather_observation", Integer.class);
	}

	private void writeEvidence() throws Exception {
		Files.writeString(Path.of("target/weather-pipeline-evidence.json"), json.writeValueAsString(evidence));
	}

	private static final class MutableClock extends Clock {
		private volatile Instant now = START;
		@Override
		public Instant instant() { return now; }
		@Override
		public ZoneId getZone() { return ZoneOffset.UTC; }
		@Override
		public Clock withZone(ZoneId zone) { return this; }
		void advance(long seconds) { now = now.plusSeconds(seconds); }
	}
}
