package nl.tufa.poc.bme680.remeha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import nl.tufa.poc.bme680.remeha.application.RemehaAuthentication;
import nl.tufa.poc.bme680.remeha.application.RemehaCollector;
import nl.tufa.poc.bme680.remeha.application.RemehaEnergyIngestion;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaDashboardClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository;
import nl.tufa.poc.bme680.remeha.infrastructure.Slf4jRemehaCollectionEvents;
import nl.tufa.poc.bme680.remeha.infrastructure.api.RemehaResponseReader;

class RemehaCollectionLoggingTest {
	private static final String PRIVATE = "fixture-private-token-appliance-password";
	private final Logger logger = (Logger) LoggerFactory.getLogger(Slf4jRemehaCollectionEvents.class);
	private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
	private final RemehaTestClock clock = new RemehaTestClock();
	private final Slf4jRemehaCollectionEvents events = new Slf4jRemehaCollectionEvents();
	private RemehaAuthentication auth;
	private RemehaDashboardClient client;
	private RemehaCollectionStore store;
	private RemehaCollector collector;
	private Level originalLevel;

	@BeforeEach
	void setup() {
		originalLevel = logger.getLevel();
		logger.setLevel(Level.WARN);
		logs.start();
		logger.addAppender(logs);
		auth = mock(RemehaAuthentication.class);
		client = mock(RemehaDashboardClient.class);
		store = mock(RemehaCollectionStore.class);
		when(store.claim(any())).thenReturn(Optional.of(new RemehaCollectionStore.Claim("fixture-source", "fixture-owner",
				clock.instant().plusSeconds(120))));
		when(auth.access()).thenReturn(new RemehaAuthentication.Access(PRIVATE, 7));
		when(store.current(any(), org.mockito.ArgumentMatchers.anyLong(), any())).thenReturn(true);
		when(client.dashboard(any(), any())).thenAnswer(call -> new RemehaDashboard(call.getArgument(1), List.of()));
		collector = new RemehaCollector(auth, client, store, clock, Duration.ofSeconds(60), true, null, events);
	}

	@AfterEach
	void close() {
		logger.detachAppender(logs);
		logger.setLevel(originalLevel);
		logs.stop();
	}

	@Test
	void testAdmissionStorageFailureIsLoggedOnceBeforeExistingLocalBackoff() {
		when(store.claim(any())).thenThrow(new RemehaCollectionFailure(RemehaCollectionFailure.Reason.STORAGE));
		collector.runOnce();
		collector.runOnce();
		verify(store, times(1)).claim(any());
		assertEquals(1, logs.list.size());
		assertTrue(messages().contains("phase=ADMISSION_OR_STATUS"));
		assertTrue(messages().contains("reason=STORAGE"));
		assertSafe();
	}

	@Test
	void testUnexpectedClientAndStatusWriteFailuresNoLongerDisappearOrExposeMessages() {
		doThrow(new IllegalStateException(PRIVATE)).when(client).dashboard(any(), any());
		doThrow(new IllegalStateException(PRIVATE)).when(store).failed(any(), any(), any(), any(), any());
		collector.runOnce();
		assertTrue(messages().contains("phase=DASHBOARD"));
		assertTrue(messages().contains("phase=ADMISSION_OR_STATUS"));
		assertEquals(2, logs.list.size());
		assertTrue(logs.list.stream().allMatch(event -> event.getLevel() == Level.ERROR));
		assertSafe();
	}

	@Test
	void testEnergyRangeFailureLogsGranularityWindowAndDistanceNotProviderValues() {
		var repository = mock(RemehaEnergyRepository.class);
		var energyClient = mock(RemehaEnergyClient.class);
		var ingestion = new RemehaEnergyIngestion(repository, energyClient, events);
		var request = RemehaEnergyRequest.recent("fixture-source", PRIVATE, Granularity.MONTHLY, clock.instant());
		var response = new RemehaResponseReader().energy(("{\"data\":[{\"timeStamp\":\""
				+ request.validationUpperExclusive().plusSeconds(60) + "\",\"heatingEnergyConsumed\":12345.6789}]}")
				.getBytes(StandardCharsets.UTF_8));
		when(energyClient.energy(any(), any())).thenReturn(response);
		var attempt = ingestion.fetch(PRIVATE, request, clock.instant());
		assertEquals(RemehaCollectionFailure.Reason.RESPONSE, attempt.failure());
		for (String expected : List.of("event=validation_failed", "granularity=MONTHLY", "detail=AFTER_WINDOW",
				"rows=1", "outside_window_seconds=60", "margin_hours=36", "request_from=", "request_to=",
				"accepted_until_exclusive=2027-02-02T12:00:00Z")) {
			assertTrue(messages().contains(expected), expected);
		}
		assertFalse(messages().contains("12345.6789"));
		assertSafe();
	}

	private String messages() {
		return logs.list.stream().map(ILoggingEvent::getFormattedMessage).collect(java.util.stream.Collectors.joining("\n"));
	}

	private void assertSafe() {
		assertFalse(messages().contains(PRIVATE));
		assertTrue(logs.list.stream().allMatch(event -> event.getThrowableProxy() == null));
	}
}
