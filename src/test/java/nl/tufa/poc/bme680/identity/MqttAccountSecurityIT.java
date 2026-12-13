package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.apache.camel.CamelContext;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import nl.tufa.poc.bme680.App;
import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.DatabaseFixtureExtension;
import nl.tufa.poc.bme680.config.ManagedMqttBroker;
import nl.tufa.poc.bme680.identity.application.IssuedMqttCredential;
import nl.tufa.poc.bme680.identity.application.MqttAuthenticationService;
import nl.tufa.poc.bme680.identity.application.MqttAuthorizationService;
import nl.tufa.poc.bme680.identity.application.MqttBrokerUnavailableException;
import nl.tufa.poc.bme680.identity.application.MqttAdministrationService;
import nl.tufa.poc.bme680.identity.application.MqttDeletionResult;
import nl.tufa.poc.bme680.identity.application.MqttIdentitySummary;
import nl.tufa.poc.bme680.identity.application.MqttManagementException;
import nl.tufa.poc.bme680.identity.application.UserAdministrationService;
import nl.tufa.poc.bme680.identity.application.port.MqttAdministrationTransaction;
import nl.tufa.poc.bme680.identity.application.port.MqttSecretGenerator;
import nl.tufa.poc.bme680.identity.application.port.PasswordHasher;
import nl.tufa.poc.bme680.identity.application.port.PasswordVerifier;
import nl.tufa.poc.bme680.identity.application.port.MqttSessionBarrier;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.model.MqttGrant;
import nl.tufa.poc.bme680.identity.domain.model.MqttGrant.Permission;
import nl.tufa.poc.bme680.identity.domain.model.MqttIdentity.Kind;
import nl.tufa.poc.bme680.identity.domain.port.MqttIdentityRepository;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.IdentityConstraintProbeRepository;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.SpringDataHttpUserRepository;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.MeasurementConstraintProbeRepository;
import tools.jackson.databind.json.JsonMapper;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith({OutputCaptureExtension.class, DatabaseFixtureExtension.class})
class MqttAccountSecurityIT {
	private final String prefix = "mqtt" + UUID.randomUUID().toString().replace("-", "");
	private final String admin = prefix + "admin";
	private final String adminPassword = "test-" + UUID.randomUUID();
	private final JsonMapper json = JsonMapper.builder().build();
	private DatabaseFixture database;
	private ConfigurableApplicationContext context;
	private MockMvc mvc;
	private MqttIdentityRepository identities;
	private int mqttPort;

	@BeforeAll
	void start(DatabaseFixture fixture) throws Exception {
		database = fixture;
		int port;
		try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
			port = socket.getLocalPort();
		}
		mqttPort = port;
		context = new SpringApplicationBuilder(App.class).web(WebApplicationType.SERVLET)
				.initializers(application -> TestPropertyValues.of(database.springProperties()).and(
						"server.address=127.0.0.1", "server.port=0",
						"mqtt.broker.host=127.0.0.1", "mqtt.broker.port=" + port,
						"mqtt.client-id=management-" + UUID.randomUUID(),
						"mqtt.producer.enabled=false",
						"camel.component.paho.broker-url=tcp://127.0.0.1:" + port,
						"BOOTSTRAP_ADMIN_USERNAME=" + admin, "BOOTSTRAP_ADMIN_PASSWORD=" + adminPassword)
						.applyTo(application)).run();
		mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context).apply(springSecurity()).build();
		identities = context.getBean(MqttIdentityRepository.class);
	}

	@AfterAll
	void close() {
		try {
			if (context != null) {
				var probes = context.getBean(IdentityConstraintProbeRepository.class);
				probes.deleteGrants(prefix + "%");
				probes.deleteMqttIdentities(prefix + "%");
				probes.deleteMqttReservations(prefix + "%");
				context.getBean(MeasurementConstraintProbeRepository.class).deleteOwnedMeasurements(prefix + "%");
				var users = context.getBean(SpringDataHttpUserRepository.class);
				users.findAll().stream().filter(user -> user.getUsername().startsWith(prefix))
						.forEach(user -> users.deleteById(user.getId()));
			}
		} finally {
			if (context != null) {
				context.close();
			}
			if (database != null) {
				database.close();
			}
		}
	}

	@Test
	void testOnlyAdministratorsCanProvisionInspectRotateOrDisableAndIdsCannotEscapeTopics() throws Exception {
		var users = context.getBean(UserAdministrationService.class);
		users.create(prefix + "user", "test-user-secret", true, Set.of(Role.USER));
		users.create(prefix + "sensor", "test-sensor-secret", true, Set.of(Role.SENSOR));
		mvc.perform(get("/admin/mqtt-identities")).andExpect(status().isUnauthorized());
		for (String role : List.of("user", "sensor")) {
			String password = "test-" + role + "-secret";
			mvc.perform(get("/admin/mqtt-identities").with(httpBasic(prefix + role, password)))
					.andExpect(status().isForbidden());
			mvc.perform(post("/admin/mqtt-identities/devices").with(httpBasic(prefix + role, password))
							.contentType("application/json").content(deviceBody(prefix + "denied", prefix + "denied")))
					.andExpect(status().isForbidden());
			mvc.perform(post("/admin/mqtt-identities/services").with(httpBasic(prefix + role, password))
							.contentType("application/json").content("{\"username\":\"denied\"}"))
					.andExpect(status().isForbidden());
			mvc.perform(post("/admin/mqtt-identities/1/credentials").with(httpBasic(prefix + role, password))
							.contentType("application/json").content("{}")).andExpect(status().isForbidden());
			mvc.perform(put("/admin/mqtt-identities/1/enabled").with(httpBasic(prefix + role, password))
							.contentType("application/json").content("{\"enabled\":false}")).andExpect(status().isForbidden());
			mvc.perform(put("/admin/mqtt-identities/1/grants").with(httpBasic(prefix + role, password))
							.contentType("application/json").content("{}")).andExpect(status().isForbidden());
			mvc.perform(delete("/admin/mqtt-identities/1/grants").with(httpBasic(prefix + role, password))
							.contentType("application/json").content("{}")).andExpect(status().isForbidden());
			mvc.perform(delete("/admin/mqtt-identities/1").with(httpBasic(prefix + role, password))
							.contentType("application/json").content("{}")).andExpect(status().isForbidden());
		}
		mvc.perform(post("/admin/mqtt-identities/devices").contentType("application/json")
						.content(deviceBody("unknown", "unknown"))).andExpect(status().isUnauthorized());
		for (String id : List.of("room/other", "+", "#", "$SYS", "..", "x".repeat(65))) {
			mvc.perform(post("/admin/mqtt-identities/devices").with(httpBasic(admin, adminPassword))
							.contentType("application/json").content(deviceBody(prefix + "invalid", id)))
					.andExpect(status().isBadRequest());
		}
		var first = device(prefix + "first", prefix + "first");
		var second = device(prefix + "second", prefix + "second");
		assertNotEquals(first.secret(), second.secret());
		assertEquals(List.of(new MqttGrant(first.identity().id(), "sensors/" + prefix + "first/measur", Permission.PUBLISH)),
				first.identity().grants());
		assertNotEquals(first.identity().grants().getFirst().topic(), second.identity().grants().getFirst().topic());
		mvc.perform(post("/admin/mqtt-identities/devices").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content(deviceBody(prefix + "first", prefix + "other")))
				.andExpect(status().isConflict());
		mvc.perform(post("/admin/mqtt-identities/devices").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content(deviceBody(prefix + "other", prefix + "first")))
				.andExpect(status().isConflict());
		mvc.perform(put("/admin/mqtt-identities/" + first.identity().id() + "/grants").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content("{}")).andExpect(status().isBadRequest());
		mvc.perform(post("/admin/mqtt-identities/services").with(httpBasic(admin, adminPassword))
						.contentType("text/plain").content("{}")).andExpect(status().isForbidden());
		mvc.perform(post("/admin/mqtt-identities/services").with(httpBasic(admin, adminPassword)).with(csrf())
						.contentType("text/plain").content("{}")).andExpect(status().isUnsupportedMediaType());
	}

	@Test
	void testRotationAndDisablePersistWithoutLeakingSecretsOrEnablingADisabledDevice(CapturedOutput output) throws Exception {
		var issued = device(prefix + "lifecycle", prefix + "lifecycle");
		long id = issued.identity().id();
		var encoder = context.getBean(PasswordEncoder.class);
		var original = identities.findById(id).orElseThrow();
		assertTrue(encoder.matches(issued.secret(), original.passwordHash().encoded()));
		var disabled = mvc.perform(put("/admin/mqtt-identities/" + id + "/enabled").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content("{\"enabled\":false}")).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		assertFalse(disabled.contains("secret"));
		assertFalse(disabled.contains("password"));
		assertFalse(identities.findById(id).orElseThrow().enabled());
		var response = mvc.perform(post("/admin/mqtt-identities/" + id + "/credentials").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content("{}")).andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", "no-store"))
				.andReturn().getResponse().getContentAsString();
		var rotated = json.readValue(response, IssuedMqttCredential.class);
		var current = identities.findById(id).orElseThrow();
		assertFalse(current.enabled());
		assertNotEquals(issued.secret(), rotated.secret());
		assertTrue(encoder.matches(rotated.secret(), current.passwordHash().encoded()));
		assertFalse(encoder.matches(issued.secret(), current.passwordHash().encoded()));
		assertEquals(issued.identity().grants(), rotated.identity().grants());
		String list = mvc.perform(get("/admin/mqtt-identities").with(httpBasic(admin, adminPassword)))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		assertFalse(list.contains("\"secret\""));
		assertFalse(list.contains("password"));
		assertFalse(list.contains(issued.secret()));
		assertFalse(list.contains(rotated.secret()));
		assertFalse(output.getAll().contains(issued.secret()));
		assertFalse(output.getAll().contains(rotated.secret()));
		assertFalse(output.getAll().contains(current.passwordHash().encoded()));
		mvc.perform(put("/admin/mqtt-identities/" + id + "/enabled").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content("{}")).andExpect(status().isBadRequest());
		mvc.perform(post("/admin/mqtt-identities/-1/credentials").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content("{}")).andExpect(status().isNotFound());
	}

	@Test
	void testServiceAccountsReceiveExactSubscriptionsRegardlessOfCreationOrderAndNeverAuthenticateHttp() throws Exception {
		var backend = service(admin); // Same name as HTTP admin, but an independent credential domain.
		assertTrue(backend.identity().grants().stream().allMatch(grant -> grant.permission() == Permission.SUBSCRIBE));
		assertTrue(context.getBean(CamelContext.class).getRouteController().getRouteStatus("mqtt-producer").isStopped());
		var later = device(prefix + "later", prefix + "later");
		assertTrue(identities.findGrants(backend.identity().id()).contains(
				new MqttGrant(backend.identity().id(), later.identity().grants().getFirst().topic(), Permission.SUBSCRIBE)));
		var after = service(prefix + "backendAfter");
		Set<String> topics = identities.findAll().stream().filter(identity -> identity.kind() == Kind.DEVICE)
				.map(identity -> "sensors/" + identity.deviceId() + "/measur").collect(Collectors.toSet());
		assertEquals(topics, after.identity().grants().stream().map(MqttGrant::topic).collect(Collectors.toSet()));
		assertTrue(after.identity().grants().stream().allMatch(grant -> grant.permission() == Permission.SUBSCRIBE));
		mvc.perform(get("/admin/users").with(httpBasic(admin, backend.secret()))).andExpect(status().isUnauthorized());
		var start = new CountDownLatch(1);
		var administration = context.getBean(MqttAdministrationService.class);
		try (var executor = Executors.newFixedThreadPool(2)) {
			var createdDevice = executor.submit(() -> {
				start.await();
				return administration.createDevice(prefix + "raceDevice", prefix + "raceDevice");
			});
			var createdService = executor.submit(() -> {
				start.await();
				return administration.createService(prefix + "raceService");
			});
			start.countDown();
			var device = createdDevice.get(15, TimeUnit.SECONDS);
			var account = createdService.get(15, TimeUnit.SECONDS);
			assertTrue(identities.findGrants(account.identity().id()).contains(new MqttGrant(
					account.identity().id(), device.identity().grants().getFirst().topic(), Permission.SUBSCRIBE)));
		}
	}

	@Test
	void testServiceReceivesPermittedDeviceMeasurementsAndAuthorizedRetainedReplay() throws Exception {
		var device = device(prefix + "allowedDevice", prefix + "allowedDevice");
		var backend = service(prefix + "allowedBackend");
		String topic = device.identity().grants().getFirst().topic();
		var received = new java.util.concurrent.LinkedBlockingQueue<String>();
		try (var publisher = connect(mqttPort, device.identity().clientIds().getFirst(), device.identity().username(), device.secret());
			 var observer = connect(mqttPort, backend.identity().clientIds().getFirst(), backend.identity().username(), backend.secret())) {
			publisher.publish(topic, "measurement".getBytes(java.nio.charset.StandardCharsets.UTF_8), 1, true);
			collectMessages(observer, received);
			observer.subscribe(topic, 1);
			assertEquals(topic + "=measurement", received.poll(5, TimeUnit.SECONDS));
			publisher.publish(topic, "next-measurement".getBytes(java.nio.charset.StandardCharsets.UTF_8), 1, false);
			assertEquals(topic + "=next-measurement", received.poll(5, TimeUnit.SECONDS));
			identities.addGrant(new MqttGrant(backend.identity().id(), topic, Permission.PUBLISH));
			observer.publish(topic, "explicit-service-grant".getBytes(java.nio.charset.StandardCharsets.UTF_8), 1, false);
			assertEquals(topic + "=explicit-service-grant", received.poll(5, TimeUnit.SECONDS));
			publisher.publish(topic, new byte[0], 1, true);
		}
	}

	private static void collectMessages(MqttClient client, java.util.concurrent.BlockingQueue<String> received) {
		client.setCallback(new org.eclipse.paho.client.mqttv3.MqttCallback() {
			public void connectionLost(Throwable cause) { }
			public void deliveryComplete(org.eclipse.paho.client.mqttv3.IMqttDeliveryToken token) { }
			public void messageArrived(String topic, org.eclipse.paho.client.mqttv3.MqttMessage message) {
				received.add(topic + "=" + new String(message.getPayload(), java.nio.charset.StandardCharsets.UTF_8));
			}
		});
	}

	@Test
	void testRealBrokerRejectsAnonymousInvalidHttpOnlyAndCrossPrincipalCollisions(CapturedOutput output) throws Exception {
		var device = device(prefix + "wire", prefix + "wire");
		var other = device(prefix + "otherWire", prefix + "otherWire");
		String id = device.identity().clientIds().getFirst();
		try (var client = connect(mqttPort, id, device.identity().username(), device.secret())) {
			rejected(mqttPort, "anonymous", null, null);
			rejected(mqttPort, id, device.identity().username(), "wrong-password");
			rejected(mqttPort, id, other.identity().username(), other.secret());
			rejected(mqttPort, admin + ":v1", admin, adminPassword);
			rejected(mqttPort, "unknown:v1", "unknown", "wrong-password");
			rejected(mqttPort, id, device.identity().username(), null);
			rejected(mqttPort, device.identity().username() + ":v1:forbidden", device.identity().username(), device.secret());
			assertTrue(client.isConnected(), "Forged IDs must be rejected before Moquette can replace a session");
			client.publish("sensors/" + prefix + "wire/measur", new byte[] {1}, 1, false);
		}
		assertTrue(output.getAll().contains("MQTT authentication denied"));
		assertFalse(output.getAll().contains(device.secret()));
		assertFalse(output.getAll().contains(other.secret()));
	}

	@Test
	void testRealBrokerRevokesAllConnectionsOnRotateAndDisableAndFencesOldIds() throws Exception {
		var service = service(prefix + "live");
		var adminService = context.getBean(MqttAdministrationService.class);
		try (var consumer = connect(mqttPort, service.identity().clientIds().getFirst(), service.identity().username(), service.secret());
			 var producer = connect(mqttPort, service.identity().clientIds().getLast(), service.identity().username(), service.secret())) {
			// This account has no devices yet in some test orders; session revocation needs no subscription.
			var rotated = adminService.rotate(service.identity().id());
			awaitDisconnected(consumer);
			awaitDisconnected(producer);
			rejected(mqttPort, service.identity().clientIds().getFirst(), service.identity().username(), service.secret());
			rejected(mqttPort, service.identity().clientIds().getFirst(), service.identity().username(), rotated.secret());
			rejected(mqttPort, rotated.identity().clientIds().getFirst(), service.identity().username(), service.secret());
			try (var fresh = connect(mqttPort, rotated.identity().clientIds().getFirst(), service.identity().username(), rotated.secret())) {
				var disabled = adminService.setEnabled(service.identity().id(), false);
				awaitDisconnected(fresh);
				rejected(mqttPort, disabled.clientIds().getFirst(), service.identity().username(), rotated.secret());
				adminService.setEnabled(service.identity().id(), true);
				rejected(mqttPort, rotated.identity().clientIds().getFirst(), service.identity().username(), rotated.secret());
				try (var enabled = connect(mqttPort, disabled.clientIds().getFirst(), service.identity().username(), rotated.secret())) {
					assertTrue(enabled.isConnected());
				}
			}
		}
	}

	@Test
	void testConnectAlreadyCheckingAnOldSecretCannotSurviveTheRestartBarrier() throws Exception {
		var account = device(prefix + "racingWire", prefix + "racingWire");
		var enteredStore = new CountDownLatch(1);
		var releaseStore = new CountDownLatch(1);
		var blocked = mock(MqttIdentityRepository.class, delegatesTo(identities));
		org.mockito.Mockito.doAnswer(invocation -> {
			var snapshot = identities.findByUsername(account.identity().username());
			enteredStore.countDown();
			if (!releaseStore.await(10, TimeUnit.SECONDS)) {
				throw new IllegalStateException("Timed out releasing authentication");
			}
			return snapshot;
		}).when(blocked).findByUsername(account.identity().username());
		var authentication = new MqttAuthenticationService(blocked, context.getBean(PasswordVerifier.class));
		int port;
		try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			port = socket.getLocalPort();
		}
		var properties = new java.util.Properties();
		properties.setProperty("host", "127.0.0.1");
		properties.setProperty("port", Integer.toString(port));
		properties.setProperty("allow_anonymous", "false");
		properties.setProperty("persistence_enabled", "false");
		properties.setProperty("telemetry_enabled", "false");
		var broker = new ManagedMqttBroker(properties, authentication, new MqttAuthorizationService(blocked));
		try (var executor = Executors.newFixedThreadPool(2)) {
			broker.start();
			var connecting = executor.submit(() -> {
				try {
					return connect(port, account.identity().clientIds().getFirst(), account.identity().username(), account.secret());
				} catch (MqttException refusedOrClosed) {
					return null;
				}
			});
			assertTrue(enteredStore.await(5, TimeUnit.SECONDS));
			var barrierEntered = new CountDownLatch(1);
			var rotating = executor.submit(() -> {
				barrierEntered.countDown();
				return broker.withDisconnectedSessions(() ->
						context.getBean(MqttAdministrationService.class).rotate(account.identity().id()));
			});
			assertTrue(barrierEntered.await(5, TimeUnit.SECONDS));
			releaseStore.countDown();
			var rotated = rotating.get(30, TimeUnit.SECONDS);
			try (var old = connecting.get(5, TimeUnit.SECONDS)) {
				if (old != null) {
					awaitDisconnected(old);
				}
			}
			rejected(port, account.identity().clientIds().getFirst(), account.identity().username(), account.secret());
			try (var fresh = connect(port, rotated.identity().clientIds().getFirst(), rotated.identity().username(), rotated.secret())) {
				assertTrue(fresh.isConnected());
			}
		} finally {
			releaseStore.countDown();
			broker.stop();
		}
	}

	@Test
	void testRestartFailureKeepsAdmissionClosedAndAnAdministrativeRetryRecovers() throws Exception {
		var account = device(prefix + "restart", prefix + "restart");
		var authentication = context.getBean(MqttAuthenticationService.class);
		int port;
		try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			port = socket.getLocalPort();
		}
		var properties = new java.util.Properties();
		properties.setProperty("host", "127.0.0.1");
		properties.setProperty("port", Integer.toString(port));
		properties.setProperty("allow_anonymous", "false");
		properties.setProperty("persistence_enabled", "false");
		properties.setProperty("telemetry_enabled", "false");
		var broker = new ManagedMqttBroker(properties, authentication, new MqttAuthorizationService(identities));
		java.util.concurrent.atomic.AtomicReference<ServerSocket> blocker = new java.util.concurrent.atomic.AtomicReference<>();
		try {
			broker.start();
			try (var connected = connect(port, account.identity().clientIds().getFirst(), account.identity().username(), account.secret())) {
				assertThrows(IllegalStateException.class, () -> broker.withDisconnectedSessions(() -> {
					throw new IllegalStateException("Simulated failed transaction");
				}));
				awaitDisconnected(connected);
			}
			rejected(port, account.identity().clientIds().getFirst(), account.identity().username(), account.secret());
			assertThrows(MqttBrokerUnavailableException.class,
					() -> broker.withDisconnectedSessions(() -> {
						try {
							blocker.set(new ServerSocket(port, 1, InetAddress.getLoopbackAddress()));
						} catch (java.io.IOException e) {
							throw new java.io.UncheckedIOException(e);
						}
						return null;
					}));
			blocker.get().close();
			broker.withDisconnectedSessions(() -> null);
			try (var recovered = connect(port, account.identity().clientIds().getFirst(), account.identity().username(), account.secret())) {
				assertTrue(recovered.isConnected());
			}
		} finally {
			if (blocker.get() != null) {
				blocker.get().close();
			}
			broker.stop();
		}
	}

	@Test
	void testMalformedUtf8AndStorageOutageFailClosedAtTheWire() throws Exception {
		var device = device(prefix + "failureWire", prefix + "failureWire");
		// A separate real listener uses the real persistence adapter until the injected store outage.
		var failing = mock(MqttIdentityRepository.class, delegatesTo(identities));
		var authentication = new MqttAuthenticationService(failing, context.getBean(PasswordVerifier.class));
		int port;
		try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			port = socket.getLocalPort();
		}
		var properties = new java.util.Properties();
		properties.setProperty("host", "127.0.0.1");
		properties.setProperty("port", Integer.toString(port));
		properties.setProperty("allow_anonymous", "false");
		properties.setProperty("persistence_enabled", "false");
		properties.setProperty("telemetry_enabled", "false");
		var broker = new ManagedMqttBroker(properties, authentication, new MqttAuthorizationService(failing));
		try {
			broker.start();
			try (var valid = connect(port, device.identity().clientIds().getFirst(), device.identity().username(), device.secret())) {
				assertTrue(valid.isConnected());
			}
			assertMalformedPasswordRejected(port, device);
			org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("Injected outage"))
					.when(failing).findByUsername(device.identity().username());
			rejected(port, device.identity().clientIds().getFirst(), device.identity().username(), device.secret());
		} finally {
			broker.stop();
		}
	}

	private static MqttClient connect(int port, String id, String username, String secret) throws Exception {
		var client = new MqttClient("tcp://127.0.0.1:" + port, id, new MemoryPersistence()) {
			@Override
			public void close() throws MqttException {
				if (isConnected()) {
					disconnect();
				}
				super.close();
			}
		};
		var options = new MqttConnectOptions();
		options.setConnectionTimeout(3);
		options.setCleanSession(true);
		options.setMqttVersion(MqttConnectOptions.MQTT_VERSION_3_1_1);
		if (username != null) {
			options.setUserName(username);
		}
		if (secret != null) {
			options.setPassword(secret.toCharArray());
		}
		client.setTimeToWait(5000);
		try {
			client.connect(options);
			return client;
		} catch (Exception failure) {
			client.close();
			throw failure;
		}
	}

	private static void rejected(int port, String id, String username, String secret) {
		assertThrows(MqttException.class, () -> {
			try (var unexpected = connect(port, id, username, secret)) {
				unexpected.disconnect();
			}
		});
	}

	private static void awaitDisconnected(MqttClient client) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (client.isConnected() && System.nanoTime() < deadline) {
			Thread.sleep(20);
		}
		assertFalse(client.isConnected());
	}

	private static void assertMalformedPasswordRejected(int port, IssuedMqttCredential device) throws Exception {
		var bytes = new java.io.ByteArrayOutputStream();
		try (var packet = new java.io.DataOutputStream(bytes)) {
			packet.writeUTF("MQTT");
			packet.writeByte(4);
			packet.writeByte(0xc2); // username + password + clean session
			packet.writeShort(10);
			packet.writeUTF(device.identity().clientIds().getFirst());
			packet.writeUTF(device.identity().username());
			packet.writeShort(2);
			packet.write(new byte[] {(byte) 0xc3, 0x28}); // malformed UTF-8
		}
		try (var socket = new java.net.Socket("127.0.0.1", port)) {
			socket.setSoTimeout(5000);
			var out = socket.getOutputStream();
			out.write(0x10);
			int length = bytes.size();
			do {
				int digit = length % 128;
				length /= 128;
				out.write(length > 0 ? digit | 0x80 : digit);
			} while (length > 0);
			out.write(bytes.toByteArray());
			out.flush();
			byte[] connack = socket.getInputStream().readNBytes(4);
			assertTrue(connack.length == 0 || (connack.length == 4 && connack[3] != 0));
		}
	}

	@Test
	void testFailedGrantProvisioningRollsBackTheDeviceAndItsOwnPublishGrant() throws Exception {
		service(prefix + "failureBackend");
		MqttIdentityRepository failing = mock(MqttIdentityRepository.class, delegatesTo(identities));
		doThrow(new IllegalStateException("Injected grant failure")).when(failing)
				.addGrant(argThat(grant -> grant.permission() == Permission.SUBSCRIBE));
		var administration = new MqttAdministrationService(failing, context.getBean(PasswordHasher.class),
				context.getBean(MqttSecretGenerator.class), context.getBean(MqttAdministrationTransaction.class), Optional.empty(),
				context.getBean(MqttSessionBarrier.class));
		assertThrows(IllegalStateException.class, () ->
				administration.createDevice(prefix + "rollback", prefix + "rollback"));
		assertTrue(identities.findByUsername(prefix + "rollback").isEmpty());
		assertTrue(identities.findByDeviceId(prefix + "rollback").isEmpty());
	}

	@Test
	void testGrantAndDeleteApisPreserveHistoryAndPermanentReservations() throws Exception {
		var administration = context.getBean(MqttAdministrationService.class);
		var device = device(prefix + "Retired", prefix + "Retired");
		var backend = service(prefix + "managedBackend");
		var measurements = context.getBean(MeasurementRepository.class);
		var reading = reading(device.identity().deviceId());
		measurements.store(reading);
		var orphan = reading(prefix + "httpHistory");
		measurements.store(orphan);
		assertThrows(MqttManagementException.class,
				() -> administration.createDevice(prefix + "unused", orphan.deviceId()));
		assertTrue(identities.findByUsername(prefix + "unused").isEmpty());

		administration.setEnabled(backend.identity().id(), false);
		String path = "/admin/mqtt-identities/" + backend.identity().id() + "/grants";
		String body = grantBody(reading.deviceId(), Permission.SUBSCRIBE);
		var revoked = json.readValue(mvc.perform(delete(path).with(httpBasic(admin, adminPassword))
						.contentType("application/json").content(body)).andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", "no-store"))
				.andReturn().getResponse().getContentAsString(), MqttIdentitySummary.class);
		assertFalse(revoked.enabled());
		assertFalse(revoked.grants().stream().anyMatch(grant -> grant.topic().equals("sensors/" + reading.deviceId() + "/measur")));
		long generation = revoked.credentialGeneration();
		assertEquals(generation, administration.revoke(backend.identity().id(), reading.deviceId(),
				Permission.SUBSCRIBE).credentialGeneration());
		var rotated = administration.rotate(backend.identity().id());
		assertFalse(rotated.identity().enabled());
		var later = device(prefix + "noHistory", prefix + "noHistory");
		assertFalse(identities.findGrants(backend.identity().id()).contains(
				new MqttGrant(backend.identity().id(), "sensors/" + reading.deviceId() + "/measur", Permission.SUBSCRIBE)));
		assertTrue(identities.findGrants(backend.identity().id()).contains(
				new MqttGrant(backend.identity().id(), "sensors/" + later.identity().deviceId() + "/measur", Permission.SUBSCRIBE)));
		mvc.perform(put(path).with(httpBasic(admin, adminPassword)).contentType("text/plain").content(body))
				.andExpect(status().isForbidden());
		for (int repeat = 0; repeat < 2; repeat++) {
			mvc.perform(put(path).with(httpBasic(admin, adminPassword)).contentType("application/json").content(body))
					.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"));
		}
		assertEquals(rotated.identity().credentialGeneration(),
				identities.findById(backend.identity().id()).orElseThrow().credentialGeneration());
		assertEquals(1, context.getBean(IdentityConstraintProbeRepository.class)
				.countExactTopic(backend.identity().id(), "sensors/" + reading.deviceId() + "/measur"));

		var deleted = json.readValue(mvc.perform(delete("/admin/mqtt-identities/" + device.identity().id())
						.with(httpBasic(admin, adminPassword)).contentType("application/json").content("{}"))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), MqttDeletionResult.class);
		var affected = deleted.affectedIdentities().stream().filter(identity -> identity.id() == backend.identity().id())
				.findFirst().orElseThrow();
		assertEquals(rotated.identity().credentialGeneration() + 1, affected.credentialGeneration());
		assertFalse(affected.enabled());
		assertTrue(identities.findById(device.identity().id()).isEmpty());
		assertTrue(identities.findGrants(device.identity().id()).isEmpty());
		assertTrue(identities.isUsernameReserved(device.identity().username()));
		assertTrue(identities.isDeviceIdReserved(reading.deviceId()));
		assertFalse(identities.isUsernameReserved(prefix + "retired"));
		assertFalse(identities.isDeviceIdReserved(prefix + "retired"));
		assertEquals(nl.tufa.poc.bme680.measurement.MeasurementSamples.persisted(reading),
				measurements.find(reading.deviceId(), reading.measuredAt()).orElseThrow());
		assertThrows(MqttManagementException.class, () -> administration.createService(device.identity().username()));
		administration.delete(later.identity().id());
		assertFalse(identities.hasDeviceHistory(later.identity().deviceId()));
		assertThrows(MqttManagementException.class,
				() -> administration.createDevice(prefix + "replacement", later.identity().deviceId()));
		mvc.perform(delete("/admin/mqtt-identities/" + backend.identity().id()).with(httpBasic(admin, adminPassword))
						.contentType("application/json").content("{}")).andExpect(status().isOk());
		assertTrue(identities.isUsernameReserved(backend.identity().username()));
		assertThrows(MqttManagementException.class, () -> administration.createService(backend.identity().username()));
	}

	@Test
	void testPermittedReconnectAndDeliveryAfterRegrantAndDisconnectOnDeviceDeletion() throws Exception {
		var device = device(prefix + "grantWire", prefix + "grantWire");
		var backend = service(prefix + "grantConsumer");
		var administration = context.getBean(MqttAdministrationService.class);
		String topic = "sensors/" + device.identity().deviceId() + "/measur";
		try (var old = connect(mqttPort, backend.identity().clientIds().getFirst(), backend.identity().username(), backend.secret())) {
			old.subscribe(topic, 1);
			administration.revoke(backend.identity().id(), device.identity().deviceId(), Permission.SUBSCRIBE);
			awaitDisconnected(old);
		}
		var granted = administration.grant(backend.identity().id(), device.identity().deviceId(), Permission.SUBSCRIBE);
		var received = new java.util.concurrent.LinkedBlockingQueue<String>();
		try (var publisher = connect(mqttPort, device.identity().clientIds().getFirst(), device.identity().username(), device.secret());
				var observer = connect(mqttPort, granted.clientIds().getFirst(), backend.identity().username(), backend.secret())) {
			collectMessages(observer, received);
			observer.subscribe(topic, 1);
			publisher.publish(topic, "permitted".getBytes(java.nio.charset.StandardCharsets.UTF_8), 1, false);
			assertEquals(topic + "=permitted", received.poll(5, TimeUnit.SECONDS));
			var deleted = administration.delete(device.identity().id());
			awaitDisconnected(observer);
			awaitDisconnected(publisher);
			var updated = deleted.affectedIdentities().stream()
					.filter(identity -> identity.id() == backend.identity().id()).findFirst().orElseThrow();
			assertTrue(updated.credentialGeneration() > granted.credentialGeneration());
			try (var remaining = connect(mqttPort, updated.clientIds().getFirst(), backend.identity().username(), backend.secret())) {
				assertTrue(remaining.isConnected());
			}
		}
	}

	@Test
	void testDeletionRollbackRestoresReservationsGrantsAndAffectedGenerations() throws Exception {
		var device = device(prefix + "deleteRollback", prefix + "deleteRollback");
		var backend = service(prefix + "rollbackConsumer");
		var before = identities.findById(backend.identity().id()).orElseThrow();
		var grants = identities.findGrants(backend.identity().id());
		var failing = mock(MqttIdentityRepository.class, delegatesTo(identities));
		doAnswer(invocation -> {
			identities.deleteIdentity(device.identity().id());
			throw new IllegalStateException("Injected delete failure");
		}).when(failing).deleteIdentity(device.identity().id());
		var administration = new MqttAdministrationService(failing, context.getBean(PasswordHasher.class),
				context.getBean(MqttSecretGenerator.class), context.getBean(MqttAdministrationTransaction.class),
				Optional.empty(), context.getBean(MqttSessionBarrier.class));
		try {
			assertThrows(IllegalStateException.class, () -> administration.delete(device.identity().id()));
			assertTrue(identities.findById(device.identity().id()).isPresent());
			assertFalse(identities.isUsernameReserved(device.identity().username()));
			assertFalse(identities.isDeviceIdReserved(device.identity().deviceId()));
			assertEquals(before, identities.findById(backend.identity().id()).orElseThrow());
			assertEquals(grants, identities.findGrants(backend.identity().id()));
		} finally {
			context.getBean(ManagedMqttBroker.class).start();
		}
	}

	@Test
	void testPostCommitDeleteRestartFailureRetainsDeletionAndReservations() throws Exception {
		var device = device(prefix + "deleteRestart", prefix + "deleteRestart");
		var backend = service(prefix + "restartConsumer");
		long generation = identities.findById(backend.identity().id()).orElseThrow().credentialGeneration();
		var broker = context.getBean(ManagedMqttBroker.class);
		var blocker = new java.util.concurrent.atomic.AtomicReference<ServerSocket>();
		var barrier = new MqttSessionBarrier() {
			@Override
			public <T> T withDisconnectedSessions(java.util.function.Supplier<T> change) {
				return broker.withDisconnectedSessions(() -> {
					T result = change.get();
					try {
						blocker.set(new ServerSocket());
						blocker.get().setReuseAddress(true);
						blocker.get().bind(new java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), mqttPort), 1);
					} catch (java.io.IOException failure) {
						throw new java.io.UncheckedIOException(failure);
					}
					return result;
				});
			}
		};
		var administration = new MqttAdministrationService(identities, context.getBean(PasswordHasher.class),
				context.getBean(MqttSecretGenerator.class), context.getBean(MqttAdministrationTransaction.class),
				Optional.empty(), barrier);
		try {
			assertThrows(MqttBrokerUnavailableException.class, () -> administration.delete(device.identity().id()));
			assertTrue(identities.findById(device.identity().id()).isEmpty());
			assertTrue(identities.isUsernameReserved(device.identity().username()));
			assertTrue(identities.isDeviceIdReserved(device.identity().deviceId()));
			assertEquals(generation + 1, identities.findById(backend.identity().id()).orElseThrow().credentialGeneration());
			assertThrows(MqttManagementException.class, () -> administration.delete(device.identity().id()));
		} finally {
			if (blocker.get() != null) {
				blocker.get().close();
			}
			broker.start();
		}
	}

	@Test
	void testConcurrentDeleteAndReprovisionCannotReuseAnIdentity() throws Exception {
		var device = device(prefix + "deleteRace", prefix + "deleteRace");
		var administration = context.getBean(MqttAdministrationService.class);
		var start = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(2)) {
			var deleting = executor.submit(() -> {
				start.await();
				return administration.delete(device.identity().id());
			});
			var provisioning = executor.submit(() -> {
				start.await();
				return assertThrows(MqttManagementException.class,
						() -> administration.createDevice(device.identity().username(), device.identity().deviceId()));
			});
			start.countDown();
			deleting.get(30, TimeUnit.SECONDS);
			assertEquals(MqttManagementException.Reason.CONFLICT, provisioning.get(30, TimeUnit.SECONDS).reason());
		}
		assertTrue(identities.isUsernameReserved(device.identity().username()));
		assertTrue(identities.isDeviceIdReserved(device.identity().deviceId()));
	}

	private static Measurement reading(String deviceId) {
		return Measurement.builder().deviceId(deviceId).stationName("mqtt-lifecycle")
				.measuredAt(Instant.parse("2026-11-22T14:40:59Z"))
				.receivedAt(Instant.parse("2026-12-01T17:40:20.934Z"))
				.temperature(new BigDecimal("18.293")).humidity(new BigDecimal("51.787"))
				.airPressure(new BigDecimal("1013.890")).gasResistance(new BigDecimal("1146.9"))
				.batteryVoltage(new BigDecimal("3.836")).build();
	}

	private static String grantBody(String deviceId, Permission permission) {
		return "{\"deviceId\":\"" + deviceId + "\",\"permission\":\"" + permission + "\"}";
	}

	private IssuedMqttCredential device(String username, String deviceId) throws Exception {
		var response = mvc.perform(post("/admin/mqtt-identities/devices").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content(deviceBody(username, deviceId)))
				.andExpect(status().isCreated()).andExpect(header().string("Cache-Control", "no-store"))
				.andReturn().getResponse().getContentAsString();
		assertFalse(response.contains("password"));
		var issued = json.readValue(response, IssuedMqttCredential.class);
		assertTrue(issued.secret().matches("[A-Za-z0-9_-]{43}"));
		return issued;
	}

	private IssuedMqttCredential service(String username) throws Exception {
		var response = mvc.perform(post("/admin/mqtt-identities/services").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content("{\"username\":\"" + username + "\"}"))
				.andExpect(status().isCreated()).andExpect(header().string("Cache-Control", "no-store"))
				.andReturn().getResponse().getContentAsString();
		return json.readValue(response, IssuedMqttCredential.class);
	}

	private static String deviceBody(String username, String deviceId) {
		return "{\"username\":\"" + username + "\",\"deviceId\":\"" + deviceId + "\"}";
	}
}
