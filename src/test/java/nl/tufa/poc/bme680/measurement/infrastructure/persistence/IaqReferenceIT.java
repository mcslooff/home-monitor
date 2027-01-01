package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.camel.spring.boot.CamelAutoConfiguration;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.DatabaseFixtureExtension;
import nl.tufa.poc.bme680.dashboard.application.ReadLiveMeasurements;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.HttpUserEntity;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.SpringDataHttpUserRepository;
import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.measurement.domain.model.IndicativeIaq;
import nl.tufa.poc.bme680.measurement.domain.model.IaqReference;
import nl.tufa.poc.bme680.measurement.infrastructure.MeasurementReadConfiguration;

/** Disposable stored-value/read-only proof, including a full-week, 25-source cold batch. */
@Timeout(300)
@ExtendWith(DatabaseFixtureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class IaqReferenceIT {
	private static final Instant END = Instant.parse("2027-01-01T12:00:00Z");
	private static final Instant NOW = END.plusSeconds(1800);
	private static final DateTimeFormatter SQL_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);
	private ConfigurableApplicationContext context;
	private JdbcTemplate jdbc;
	private ReadMeasurements reads;
	private String prefix;
	private boolean largeFixture;

	@BeforeAll
	void start(DatabaseFixture database) {
		assertTrue(database.isDisposable());
		context = new SpringApplicationBuilder(Configuration.class).web(WebApplicationType.NONE)
				.initializers(app -> TestPropertyValues.of(database.springProperties())
						.and("spring.jpa.properties.hibernate.generate_statistics=true",
								"logging.level.org.hibernate.engine.internal.StatisticalLoggingSessionEventListener=OFF").applyTo(app))
				.run();
		jdbc = new JdbcTemplate(database.dataSource());
		reads = context.getBean(ReadMeasurements.class);
	}

	@BeforeEach
	void ownRows() { prefix = "iaq" + UUID.randomUUID().toString().replace("-", ""); }

	@AfterEach
	void cleanOwnedRows() {
		if (!largeFixture) jdbc.update("DELETE FROM measurement WHERE device_id >= ? AND device_id < ?", prefix, prefix + "~");
	}

	@AfterAll
	void stop() { if (context != null) context.close(); }

	@Test
	void testUtcHoursHalfOpenBoundsVersionsAndStoredCompensationNotRawRecalculation() {
		var window = new IaqReference.Window(prefix, END, 1, 1);
		for (int hour = 1; hour <= 72; hour++) {
			seed(prefix, END.minusSeconds(hour * 3600L), "90", 1);
			seed(prefix, END.minusSeconds(hour * 3600L).plusSeconds(120), "110", 1);
		}
		seed(prefix, window.from(), "400", 1); // Inclusive first second.
		seed(prefix, window.from().minusSeconds(1), "999999", 1);
		seed(prefix, END, "999999", 1); // The entire latest hour is excluded.
		seed(prefix, NOW, "50", 1);
		seed(prefix, END.minusSeconds(3500), "0", 1);
		seed(prefix, END.minusSeconds(3499), "-1", 1);
		seed(prefix, END.minusSeconds(3498), "999999", 2);
		seed(prefix, END.minusSeconds(3497), "999999", null);
		seed(prefix + "Other", END.minusSeconds(3600), "999999", 1);
		var oldZone = java.util.TimeZone.getDefault();
		try {
			java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Pacific/Auckland"));
			var hours = reads.iaqHours(List.of(window));
			assertEquals(73, hours.size());
			assertEquals(145, hours.stream().mapToLong(IaqReference.Hour::count).sum());
			var reference = IaqReference.from(window, hours, NOW);
			assertEquals(0, new BigDecimal("100").compareTo(reference.baseline()));
			var latest = reads.latest(prefix);
			assertEquals(new BigDecimal("50.000000"), latest.calculated().compensatedGasResistance());
			assertEquals(250, IndicativeIaq.evaluate(latest.calculated(), false, reference, false).index());
		} finally {
			java.util.TimeZone.setDefault(oldZone);
		}
	}

	@Test
	void testWarmCacheUsesNewLatestRowAndLateHistoricalDataOnlyAfterExpiryAndRestart() {
		for (int hour = 1; hour <= 72; hour++) seed(prefix, END.minusSeconds(hour * 3600L), "100", 1);
		seed(prefix, NOW, "50", 1);
		var clock = org.mockito.Mockito.mock(Clock.class);
		org.mockito.Mockito.when(clock.instant()).thenReturn(NOW);
		var service = new ReadLiveMeasurements(reads, clock, Duration.ofMinutes(5));
		assertEquals(250, service.source(prefix).readings().getFirst().iaq().index());
		seed(prefix, NOW.plusSeconds(1), "25", 1);
		org.mockito.Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(1));
		assertEquals(375, service.source(prefix).readings().getFirst().iaq().index());
		for (int hour = 1; hour <= 10; hour++) seed(prefix, END.minusSeconds(hour * 3600L).plusSeconds(30), "300", 1);
		assertEquals(375, service.source(prefix).readings().getFirst().iaq().index());
		org.mockito.Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(901));
		assertEquals(438, service.source(prefix).readings().getFirst().iaq().index());
		assertEquals(438, new ReadLiveMeasurements(reads, clock, Duration.ofMinutes(5)).source(prefix).readings().getFirst().iaq().index());
		assertEquals(NOW.plusSeconds(1), reads.latest(prefix).measuredAt(), "Late backlog must not replace the latest source row");
	}

	@Test
	@Order(Integer.MAX_VALUE)
	void testTwentyFiveVisibleSourcesFullWeekAtOneMinuteColdAndWarmQueryBudgets() throws Exception {
		largeFixture = true; // Final case: the root fixture discards this dedicated test database.
		var windows = new ArrayList<IaqReference.Window>();
		for (int source = 0; source < 25; source++) {
			String device = prefix + "s" + String.format("%03d", source);
			for (int offset = 0; offset < 10080; offset += 1000) {
				jdbc.update("""
						INSERT INTO measurement (device_id, station_name, measured_at, received_at,
							temperature, humidity, air_pressure, gas_resistance, battery_voltage,
							calculation_version, compensated_gas_resistance)
						SELECT ?, 'synthetic', TIMESTAMPADD(SECOND, (seq + ?) * 60, ?),
							TIMESTAMPADD(SECOND, (seq + ?) * 60, ?), 20, 50, 1000, 1, 3.3, 1, 100 + MOD(seq, 10)
						FROM seq_0_to_999 WHERE seq + ? < 10080
						""", device, offset, SQL_TIME.format(END.minusSeconds(7 * 86400)),
						offset, SQL_TIME.format(END.minusSeconds(7 * 86400)), offset);
			}
			seed(device, NOW, "52.25", 1);
			windows.add(new IaqReference.Window(device, END, 1, 1));
		}
		seed(prefix + "s025", NOW, "52.25", 1); // Lookahead must not get a reference query/cache entry.
		assertEquals(252_026L, jdbc.queryForObject("SELECT COUNT(*) FROM measurement WHERE device_id >= ? AND device_id < ?",
				Long.class, prefix, prefix + "~"));
		var statistics = context.getBean(EntityManagerFactory.class).unwrap(SessionFactory.class).getStatistics();
		String plan = IaqReferenceQuery.bind(context.getBean(EntityManager.class), windows, true).getSingleResult().toString();
		var live = new ReadLiveMeasurements(reads, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(5));
		long before = statistics.getPrepareStatementCount();
		long started = System.nanoTime();
		var cold = live.sources(prefix);
		long coldMs = (System.nanoTime() - started) / 1_000_000;
		long coldStatements = statistics.getPrepareStatementCount() - before;
		before = statistics.getPrepareStatementCount();
		started = System.nanoTime();
		var warm = live.sources(prefix);
		long warmMs = (System.nanoTime() - started) / 1_000_000;
		long warmStatements = statistics.getPrepareStatementCount() - before;
		var json = new tools.jackson.databind.json.JsonMapper();
		Path output = Path.of("target/iaq-query-evidence.json");
		Files.writeString(output, json.writeValueAsString(Map.ofEntries(
				Map.entry("visibleSensors", 25), Map.entry("lookaheadSensors", 1),
				Map.entry("referenceRows", 252_000), Map.entry("samplesPerHour", 60),
				Map.entry("maximumHourlyResults", 4_200), Map.entry("sqlDeadlineMs", 2000),
				Map.entry("coldAvailableScores", cold.readings().stream().filter(row -> row.iaq().available()).count()),
				Map.entry("coldStatements", coldStatements), Map.entry("warmStatements", warmStatements),
				Map.entry("coldPageMs", coldMs), Map.entry("warmPageMs", warmMs),
				Map.entry("plan", plan.replace(prefix, "fixture")))));
		assertEquals(25, cold.readings().size());
		assertEquals(prefix + "s024", cold.nextAfter());
		assertEquals(2, coldStatements, "Cold page: latest + one batch statement");
		assertEquals(1, warmStatements, "Warm page retains its original single latest read");
		assertTrue(plan.replaceAll("\\s+", "").contains("\"key\":\"uq_measurement_device_time\""));
		assertTrue(cold.readings().stream().allMatch(row -> row.iaq().available()), "Do not disguise a deadline failure as missing data");
		assertTrue(cold.readings().stream().allMatch(row -> row.iaq().index() == 250));
		assertTrue(cold.readings().stream().allMatch(row -> row.iaq().reference().filledHours() == 168));
		assertEquals(cold, warm);
	}

	private void seed(String device, Instant time, String compensation, Integer version) {
		jdbc.update("""
				INSERT INTO measurement (device_id, station_name, measured_at, received_at, temperature,
					humidity, air_pressure, gas_resistance, battery_voltage, calculation_version, compensated_gas_resistance)
				VALUES (?, 'same_label', ?, ?, 20, 50, 1000, 1, 3.3, ?, ?)
				""", device, SQL_TIME.format(time), SQL_TIME.format(time), version, new BigDecimal(compensation));
	}

	@TestConfiguration(proxyBeanMethods = false)
	@EnableAutoConfiguration(exclude = CamelAutoConfiguration.class)
	@EntityScan(basePackageClasses = {HttpUserEntity.class, MeasurementEntity.class})
	@EnableJpaRepositories(basePackageClasses = {SpringDataHttpUserRepository.class, SpringDataMeasurementRepository.class})
	@Import({JpaMeasurementReadRepositoryAdapter.class, MeasurementReadConfiguration.class})
	static class Configuration { }
}
