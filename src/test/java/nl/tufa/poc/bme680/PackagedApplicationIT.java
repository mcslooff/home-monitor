package nl.tufa.poc.bme680;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.apache.camel.spring.boot.CamelAutoConfiguration;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import nl.tufa.poc.bme680.measurement.infrastructure.persistence.MeasurementEntity;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.SpringDataMeasurementRepository;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.MeasurementConstraintProbeRepository;

@ExtendWith(DatabaseFixtureExtension.class)
class PackagedApplicationIT {

	private static DatabaseFixture database;
	private static ConfigurableApplicationContext reader;
	private static SpringDataMeasurementRepository measurements;
	private static final String BOOTSTRAP_USERNAME = "packaged-" + UUID.randomUUID();
	private static final String BOOTSTRAP_PASSWORD = "test-" + UUID.randomUUID();
	private static final String DEVICE_ID = "packaged" + UUID.randomUUID().toString().replace("-", "");

	@BeforeAll
	static void startDatabase(DatabaseFixture fixture) {
		database = fixture;
		reader = new SpringApplicationBuilder(MeasurementReaderConfiguration.class).web(WebApplicationType.NONE)
				.initializers(application -> TestPropertyValues.of(database.springProperties()).applyTo(application)).run();
		measurements = reader.getBean(SpringDataMeasurementRepository.class);
	}

	@AfterAll
	static void stopDatabase() {
		if (database != null) {
			try {
				reader.getBean(MeasurementConstraintProbeRepository.class).deleteOwnedMeasurements(DEVICE_ID + "%");
				reader.close();
				database.removeHttpTestUser(BOOTSTRAP_USERNAME, BOOTSTRAP_PASSWORD);
				database.removeHttpTestUser(DEVICE_ID + "http", BOOTSTRAP_PASSWORD);
				database.removeMqttTestIdentities(DEVICE_ID);
			} finally {
				database.close();
			}
		}
	}

	@TempDir
	Path workingDirectory;

	@Test
	@Timeout(180)
	void testExecutableJarCommitsMeasurementsAndResumesAfterRestart() throws Exception {
		Path jar = Path.of(System.getProperty("application.jar")).toAbsolutePath();
		Path log = workingDirectory.resolve("application.log");
		assertTrue(Files.isRegularFile(jar), "Run this test with mvn verify to build the JAR first");
		int mqttPort = availablePort();
		String brokerUrl = "tcp://127.0.0.1:" + mqttPort;
		String deviceId = DEVICE_ID;
		ProcessBuilder builder = new ProcessBuilder(
				Path.of(System.getProperty("java.home"), "bin", "java").toString(),
				"-jar", jar.toString(),
				"--spring.config.location=classpath:/application.yml",
				"--server.address=127.0.0.1", "--server.port=0",
				"--mqtt.broker.host=127.0.0.1", "--mqtt.broker.port=" + mqttPort,
				"--mqtt.client-id=packaged-" + UUID.randomUUID(),
				"--mqtt.topic=sensors/" + deviceId + "/measur",
				"--mqtt.producer.enabled=false",
				"--camel.component.paho.broker-url=" + brokerUrl)
				.directory(workingDirectory.toFile())
				.redirectErrorStream(true)
				.redirectOutput(log.toFile());
		isolateEnvironment(builder);
		database.configure(builder);
		builder.environment().put("BOOTSTRAP_ADMIN_USERNAME", BOOTSTRAP_USERNAME);
		builder.environment().put("BOOTSTRAP_ADMIN_PASSWORD", BOOTSTRAP_PASSWORD);

		Process application = builder.start();
		try {
			awaitLog(application, log, "Started App in");
			assertFalse(readLog(log).contains("telemetry.moquette"));
			assertFalse(readLog(log).contains(".moquette_uuid"));
			assertFalse(Files.exists(workingDirectory.resolve("data")));
			var provisioningPort = Pattern.compile("Tomcat started on port (\\d+)").matcher(readLog(log));
			assertTrue(provisioningPort.find(), () -> readLog(log));
			String api = "http://127.0.0.1:" + provisioningPort.group(1);
			var device = provision(api, "/devices", "{\"username\":\"" + deviceId + "\",\"deviceId\":\"" + deviceId + "\"}");
			var second = provision(api, "/devices", "{\"username\":\"" + deviceId + "two\",\"deviceId\":\"" + deviceId + "two\"}");
			var service = provision(api, "/services", "{\"username\":\"" + deviceId + "-backend\"}");
			application.destroy();
			assertTrue(application.waitFor(20, TimeUnit.SECONDS));
			builder.command().removeIf(argument -> argument.startsWith("--mqtt.client-id=")
					|| argument.startsWith("--mqtt.producer.enabled="));
			builder.command().addAll(java.util.List.of(
					"--mqtt.consumer.enabled=true", "--mqtt.producer.enabled=false",
					"--mqtt.consumer.topics=sensors/" + deviceId + "/measur,sensors/" + deviceId + "two/measur",
					"--mqtt.client-id=" + service.identity().username() + ":v1",
					"--camel.component.paho.user-name=" + service.identity().username(),
					"--camel.component.paho.password=" + service.secret()));
			application = builder.start();
			awaitLog(application, log, "Started App in");
			assertTrue(readLog(log).contains("host=127.0.0.1, port=" + mqttPort),
					() -> readLog(log));
			var httpPortMatcher = Pattern.compile("Tomcat started on port (\\d+)").matcher(readLog(log));
			assertTrue(httpPortMatcher.find(), () -> readLog(log));
			int httpPort = Integer.parseInt(httpPortMatcher.group(1));
			assertTrue(httpPort > 0 && httpPort != 8180, "Expected an ephemeral HTTP port");
			assertTrue(readLog(log).contains("Started mqtt-consumer"), () -> readLog(log));
			assertTrue(readLog(log).contains("mqtt-consumer-2"), () -> readLog(log));
			assertFalse(readLog(log).contains("multiple SLF4J providers"), () -> readLog(log));

			try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
				var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + httpPort + "/bme680"))
						.timeout(Duration.ofSeconds(5))
						.header("Content-Type", "application/json")
						.POST(HttpRequest.BodyPublishers.ofString("{}")).build();
				assertEquals(401, http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
			}

			try (MqttClient anonymous = new MqttClient(brokerUrl, "anonymous", new MemoryPersistence())) {
				assertThrows(org.eclipse.paho.client.mqttv3.MqttException.class, () -> anonymous.connect());
			}
			try (MqttClient client = new MqttClient(brokerUrl, device.identity().clientIds().getFirst(),
					new MemoryPersistence())) {
				MqttConnectOptions options = new MqttConnectOptions();
				options.setConnectionTimeout(5);
				options.setCleanSession(true);
				options.setMqttVersion(MqttConnectOptions.MQTT_VERSION_3_1_1);
				options.setUserName(device.identity().username());
				options.setPassword(device.secret().toCharArray());
				client.setTimeToWait(5000);
				client.connect(options);
				try {
					String payload = """
							{
							  "timestamp": 1795478400,
							  "station": {
							    "id": "%s", "name": "Packaged smoke test",
							    "power": {"voltage": 3.3}
							  },
							  "measurement": {
							    "temperature": {"value": 21.5},
							    "airPressure": {"value": 1013},
							    "humidity": {"value": 50},
							    "gasResistance": {"value": 100}
							  }
							}
							""".formatted(deviceId);
					client.publish("sensors/" + deviceId + "/measur", payload.getBytes(StandardCharsets.UTF_8), 1, false);
					// A separate DB connection observes committed data, not a PUBACK or a log line.
					var stored = awaitMeasurement(deviceId, 1795478400);
					assertEquals(deviceId, stored.getStationName(), "MQTT topic replaces the payload station name");
					assertEquals(new BigDecimal("21.500000"), stored.getTemperature());
					assertEquals(new BigDecimal("1013.000000"), stored.getAirPressure());
					assertEquals(new BigDecimal("50.000000"), stored.getHumidity());
					assertEquals(new BigDecimal("100.000000"), stored.getGasResistance());
					assertEquals(new BigDecimal("3.300000"), stored.getBatteryVoltage());
					assertTrue(stored.getReceivedAt().isAfter(stored.getMeasuredAt().plusDays(1)));
				} finally {
					client.disconnect();
				}
			}
			publishMeasurement(brokerUrl, second, 22.25, 1795478401);
			assertEquals(new BigDecimal("22.250000"), awaitMeasurement(deviceId + "two", 1795478401).getTemperature());
			var rotated = provision("http://127.0.0.1:" + httpPort, "/" + second.identity().id() + "/credentials", "{}");
			// Repeated permitted measurements allow the SERVICE consumer time to reconnect and resubscribe.
			long reconnectDeadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
			while (findMeasurement(deviceId + "two", 1795478402).isEmpty() && System.nanoTime() < reconnectDeadline) {
				publishMeasurement(brokerUrl, rotated, 23.75, 1795478402);
				Thread.sleep(500);
			}
			assertEquals(new BigDecimal("23.750000"), awaitMeasurement(deviceId + "two", 1795478402).getTemperature());
			var snapshots = new java.util.ArrayList<>(verifyHttpStorage("http://127.0.0.1:" + httpPort));
			var mqttSnapshot = findMeasurement(deviceId, 1795478400).orElseThrow();
			snapshots.add(mqttSnapshot);
			snapshots.add(findMeasurement(deviceId + "two", 1795478401).orElseThrow());
			snapshots.add(findMeasurement(deviceId + "two", 1795478402).orElseThrow());
			var probes = reader.getBean(MeasurementConstraintProbeRepository.class);
			assertEquals(snapshots.size(), probes.countOwnedMeasurements(deviceId + "%"));
			assertFalse(readLog(log).contains(service.secret()), "SERVICE secret must not appear in application logs");
			application.destroy();
			assertTrue(application.waitFor(20, TimeUnit.SECONDS));
			assertTrue(readLog(log).contains("Measurement shutdown drained=true pending=0"));

			// Start a new JVM with the SAME database, DEVICE/SERVICE credentials, and exact topics.
			application = builder.start();
			awaitLog(application, log, "Started App in");
			assertTrue(readLog(log).contains("Started mqtt-consumer"));
			assertTrue(readLog(log).contains("mqtt-consumer-2"));
			for (var snapshot : snapshots) {
				assertSameStoredRow(snapshot, findMeasurement(snapshot.getDeviceId(),
						snapshot.getMeasuredAt().toEpochSecond(ZoneOffset.UTC)).orElseThrow());
			}
			assertEquals(snapshots.size(), probes.countOwnedMeasurements(deviceId + "%"));
			var restartedPort = Pattern.compile("Tomcat started on port (\\d+)").matcher(readLog(log));
			assertTrue(restartedPort.find());
			try (var http = HttpClient.newHttpClient()) {
				var response = http.send(HttpRequest.newBuilder(URI.create(
						"http://127.0.0.1:" + restartedPort.group(1) + "/admin/mqtt-identities"))
						.timeout(Duration.ofSeconds(5)).header("Authorization", basic(BOOTSTRAP_USERNAME)).GET().build(),
						HttpResponse.BodyHandlers.discarding());
				assertEquals(200, response.statusCode());
			}

			publishMeasurement(brokerUrl, device, 21.5, 1795478400);
			// Log only synchronizes with replay processing; row identity/content/count prove retention.
			awaitLog(application, log, "outcome=duplicate deviceId=" + deviceId + " measuredAt=");
			assertSameStoredRow(mqttSnapshot, findMeasurement(deviceId, 1795478400).orElseThrow());
			assertEquals(snapshots.size(), probes.countOwnedMeasurements(deviceId + "%"));

			long freshTimestamp = Instant.now().getEpochSecond();
			var beforeReceipt = LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1);
			publishMeasurement(brokerUrl, device, 24.125, freshTimestamp);
			var resumed = awaitMeasurement(deviceId, freshTimestamp);
			assertEquals(deviceId, resumed.getDeviceId());
			assertEquals(deviceId, resumed.getStationName());
			assertEquals(LocalDateTime.ofInstant(Instant.ofEpochSecond(freshTimestamp), ZoneOffset.UTC), resumed.getMeasuredAt());
			assertTrue(!resumed.getReceivedAt().isBefore(beforeReceipt));
			assertTrue(!resumed.getReceivedAt().isAfter(LocalDateTime.now(ZoneOffset.UTC).plusSeconds(1)));
			assertEquals(new BigDecimal("24.125000"), resumed.getTemperature());
			assertEquals(new BigDecimal("1013.000000"), resumed.getAirPressure());
			assertEquals(new BigDecimal("50.000000"), resumed.getHumidity());
			assertEquals(new BigDecimal("100.000000"), resumed.getGasResistance());
			assertEquals(new BigDecimal("3.300000"), resumed.getBatteryVoltage());
			assertEquals(snapshots.size() + 1, probes.countOwnedMeasurements(deviceId + "%"));
			assertFalse(readLog(log).contains("outcome=storage_failed"));
			assertFalse(readLog(log).contains(service.secret()), "SERVICE secret must not appear in application logs");
		} finally {
			application.destroy();
			if (!application.waitFor(15, TimeUnit.SECONDS)) {
				application.destroyForcibly();
				application.waitFor(5, TimeUnit.SECONDS);
			}
		}
		assertFalse(application.isAlive(), () -> readLog(log));
		assertTrue(readLog(log).contains("shutdown in"), () -> readLog(log));
		assertTrue(readLog(log).contains("Moquette integration has been stopped"), () -> readLog(log));
		// A terminated broker must release the port for another application/test.
		try (ServerSocket socket = new ServerSocket(mqttPort, 1, InetAddress.getByName("127.0.0.1"))) {
			assertEquals(mqttPort, socket.getLocalPort());
		}
	}

	private static nl.tufa.poc.bme680.identity.application.IssuedMqttCredential provision(
			String api, String path, String body) throws Exception {
		try (HttpClient http = HttpClient.newHttpClient()) {
			var response = http.send(HttpRequest.newBuilder(URI.create(api + "/admin/mqtt-identities" + path))
					.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
							(BOOTSTRAP_USERNAME + ":" + BOOTSTRAP_PASSWORD).getBytes(StandardCharsets.UTF_8)))
					.header("Content-Type", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(path.endsWith("/credentials") ? 200 : 201, response.statusCode());
			return tools.jackson.databind.json.JsonMapper.builder().build().readValue(response.body(),
					nl.tufa.poc.bme680.identity.application.IssuedMqttCredential.class);
		}
	}

	private static void publishMeasurement(String brokerUrl,
			nl.tufa.poc.bme680.identity.application.IssuedMqttCredential credential, double temperature,
			long timestamp) throws Exception {
		try (var client = new MqttClient(brokerUrl, credential.identity().clientIds().getFirst(), new MemoryPersistence())) {
			var options = new MqttConnectOptions();
			options.setMqttVersion(MqttConnectOptions.MQTT_VERSION_3_1_1);
			options.setUserName(credential.identity().username());
			options.setPassword(credential.secret().toCharArray());
			options.setConnectionTimeout(5);
			client.setTimeToWait(5000);
			client.connect(options);
			try {
				String payload = """
						{"timestamp":%s,
						 "station":{"id":"%s","name":"%s","power":{"voltage":3.3}},
						 "measurement":{"temperature":{"value":%s},"airPressure":{"value":1013},
						 "humidity":{"value":50},"gasResistance":{"value":100}}}
						""".formatted(timestamp, credential.identity().deviceId(), credential.identity().deviceId(), temperature);
				client.publish("sensors/" + credential.identity().deviceId() + "/measur",
						payload.getBytes(StandardCharsets.UTF_8), 1, false);
			} finally {
				client.disconnect();
			}
		}
	}

	private static java.util.List<MeasurementEntity> verifyHttpStorage(String api) throws Exception {
		String sensor = DEVICE_ID + "http";
		var snapshots = new java.util.ArrayList<MeasurementEntity>();
		try (var http = HttpClient.newHttpClient()) {
			var created = http.send(HttpRequest.newBuilder(URI.create(api + "/admin/users"))
					.header("Authorization", basic(BOOTSTRAP_USERNAME))
					.header("Content-Type", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString("""
							{"username":"%s","password":"%s","enabled":true,"roles":["SENSOR"]}
							""".formatted(sensor, BOOTSTRAP_PASSWORD))).build(), HttpResponse.BodyHandlers.discarding());
			assertEquals(201, created.statusCode());
			long fresh = Instant.now().getEpochSecond();
			for (long timestamp : new long[] {1795478400, fresh}) {
				String payload = """
						{"timestamp":%s,"station":{"id":"%s","name":"http-room","power":{"voltage":3.836}},
						 "measurement":{"temperature":{"value":18.2930000,"unit":"C"},
						 "airPressure":{"value":1013.890,"unit":"hPa"},"humidity":{"value":51.787,"unit":"%%"},
						 "gasResistance":{"value":1146.9,"unit":"kOhm"}}}
						""".formatted(timestamp, sensor);
				var before = LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1);
				var response = postMeasurement(http, api, sensor, payload);
				assertEquals(200, response.statusCode());
				assertEquals("success", response.body());
				// No polling: a successful response must already be visible as a committed row.
				var row = findMeasurement(sensor, timestamp).orElseThrow();
				assertStoredCalculations(row);
				snapshots.add(row);
				assertEquals(LocalDateTime.ofInstant(Instant.ofEpochSecond(timestamp), ZoneOffset.UTC), row.getMeasuredAt());
				assertTrue(!row.getReceivedAt().isBefore(before));
				assertTrue(!row.getReceivedAt().isAfter(LocalDateTime.now(ZoneOffset.UTC).plusSeconds(1)));
				assertEquals(new BigDecimal("18.293000"), row.getTemperature());
				assertEquals(new BigDecimal("51.787000"), row.getHumidity());
				assertEquals(new BigDecimal("1013.890000"), row.getAirPressure());
				assertEquals(new BigDecimal("1146.900000"), row.getGasResistance());
				assertEquals(new BigDecimal("3.836000"), row.getBatteryVoltage());
				assertEquals(200, postMeasurement(http, api, sensor, payload).statusCode());
				assertEquals(row.getReceivedAt(), findMeasurement(sensor, timestamp).orElseThrow().getReceivedAt());
				assertEquals(409, postMeasurement(http, api, sensor, payload.replace("18.2930000", "19.293")).statusCode());
				assertEquals(400, postMeasurement(http, api, sensor, payload.replace("hPa", "Pa")).statusCode());
				assertEquals(400, postMeasurement(http, api, sensor, payload.replace(
						"\"timestamp\":" + timestamp, "\"timestamp\":" + timestamp + ".5")).statusCode());
			}
			assertEquals(2, reader.getBean(MeasurementConstraintProbeRepository.class).countOwnedMeasurements(sensor));
		}
		return snapshots;
	}

	private static void assertSameStoredRow(MeasurementEntity expected, MeasurementEntity actual) {
		org.junit.jupiter.api.Assertions.assertAll(
				() -> assertEquals(expected.getId(), actual.getId()),
				() -> assertEquals(expected.getDeviceId(), actual.getDeviceId()),
				() -> assertEquals(expected.getStationName(), actual.getStationName()),
				() -> assertEquals(expected.getMeasuredAt(), actual.getMeasuredAt()),
				() -> assertEquals(expected.getReceivedAt(), actual.getReceivedAt()),
				() -> assertEquals(expected.getTemperature(), actual.getTemperature()),
				() -> assertEquals(expected.getHumidity(), actual.getHumidity()),
				() -> assertEquals(expected.getAirPressure(), actual.getAirPressure()),
				() -> assertEquals(expected.getGasResistance(), actual.getGasResistance()),
				() -> assertEquals(expected.getBatteryVoltage(), actual.getBatteryVoltage()),
				() -> assertEquals(expected.getCalculated().toDomain(), actual.getCalculated().toDomain()));
		assertStoredCalculations(actual);
	}

	private static void assertStoredCalculations(MeasurementEntity row) {
		var raw = new nl.tufa.poc.bme680.measurement.domain.model.Measurement(
				row.getDeviceId(), row.getStationName(), row.getMeasuredAt().toInstant(ZoneOffset.UTC),
				row.getReceivedAt().toInstant(ZoneOffset.UTC), row.getTemperature(), row.getHumidity(),
				row.getAirPressure(), row.getGasResistance(), row.getBatteryVoltage());
		assertEquals(nl.tufa.poc.bme680.measurement.domain.model.AirProperties.from(raw).stored(),
				row.getCalculated().toDomain());
	}

	private static HttpResponse<String> postMeasurement(HttpClient http, String api, String sensor, String payload)
			throws Exception {
		return http.send(HttpRequest.newBuilder(URI.create(api + "/bme680"))
				.timeout(Duration.ofSeconds(5)).header("Authorization", basic(sensor))
				.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(payload)).build(),
				HttpResponse.BodyHandlers.ofString());
	}

	private static String basic(String username) {
		return "Basic " + Base64.getEncoder().encodeToString(
				(username + ":" + BOOTSTRAP_PASSWORD).getBytes(StandardCharsets.UTF_8));
	}

	private static java.util.Optional<MeasurementEntity> findMeasurement(String device, long timestamp) {
		return measurements.findByDeviceIdAndMeasuredAt(device,
				LocalDateTime.ofInstant(Instant.ofEpochSecond(timestamp), ZoneOffset.UTC));
	}

	private static MeasurementEntity awaitMeasurement(String device, long timestamp) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
		do {
			var row = findMeasurement(device, timestamp);
			if (row.isPresent()) {
				assertStoredCalculations(row.get());
				return row.get();
			}
			Thread.sleep(100);
		} while (System.nanoTime() < deadline);
		return findMeasurement(device, timestamp).orElseThrow(() -> new AssertionError("No committed measurement for " + device));
	}

	@TestConfiguration(proxyBeanMethods = false)
	@EnableAutoConfiguration(exclude = CamelAutoConfiguration.class)
	@EntityScan(basePackageClasses = MeasurementEntity.class)
	@EnableJpaRepositories(basePackageClasses = SpringDataMeasurementRepository.class)
	static class MeasurementReaderConfiguration {
	}

	@Test
	@Timeout(90)
	void testEnvironmentAndSecretFilesSelectEffectiveListeners() throws Exception {
		Path log = workingDirectory.resolve("environment-startup.log");
		Path secrets = Files.createDirectory(workingDirectory.resolve("secrets"));
		if (Files.getFileStore(secrets).supportsFileAttributeView("posix")) {
			Files.setPosixFilePermissions(secrets, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
		}
		writeSecret(secrets.resolve("DB_PASSWORD"), database.springProperties().get("spring.datasource.password"));
		writeSecret(secrets.resolve("BOOTSTRAP_ADMIN_PASSWORD"), BOOTSTRAP_PASSWORD);
		int httpPort = availablePort();
		int mqttPort = availablePort();
		while (mqttPort == httpPort) {
			mqttPort = availablePort();
		}
		var builder = new ProcessBuilder(
				Path.of(System.getProperty("java.home"), "bin", "java").toString(),
				"-jar", Path.of(System.getProperty("application.jar")).toAbsolutePath().toString(),
				"--spring.config.location=classpath:/application.yml")
				.directory(workingDirectory.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
		isolateEnvironment(builder);
		database.configure(builder);
		var environment = builder.environment();
		environment.remove("DB_PASSWORD");
		environment.put("SPRING_CONFIG_IMPORT", "configtree:" + secrets.toAbsolutePath() + "/");
		environment.put("BOOTSTRAP_ADMIN_USERNAME", BOOTSTRAP_USERNAME);
		environment.put("SERVER_PORT", Integer.toString(httpPort));
		environment.put("MQTT_BROKER_PORT", Integer.toString(mqttPort));
		environment.put("MQTT_CONSUMER_ENABLED", "false");
		environment.put("MQTT_PRODUCER_ENABLED", "false");
		Process application = builder.start();
		try {
			awaitLog(application, log, "Started App in");
			assertTrue(readLog(log).contains("Tomcat started on port " + httpPort), () -> readLog(log));
			assertTrue(readLog(log).contains("host=127.0.0.1, port=" + mqttPort), () -> readLog(log));
			try (var http = HttpClient.newHttpClient()) {
				var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + httpPort + "/admin/users"))
						.timeout(Duration.ofSeconds(5))
						.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
								(BOOTSTRAP_USERNAME + ":" + BOOTSTRAP_PASSWORD).getBytes(StandardCharsets.UTF_8)))
						.GET().build();
				assertEquals(200, http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
			}
			assertFalse(readLog(log).contains(BOOTSTRAP_PASSWORD));
			assertFalse(readLog(log).contains(".moquette_uuid"));
			assertFalse(Files.exists(workingDirectory.resolve("data")));
		} finally {
			application.destroy();
			if (!application.waitFor(15, TimeUnit.SECONDS)) {
				application.destroyForcibly();
				application.waitFor(5, TimeUnit.SECONDS);
			}
		}
		try (var socket = new ServerSocket(mqttPort, 1, InetAddress.getLoopbackAddress())) {
			assertEquals(mqttPort, socket.getLocalPort());
		}
	}

	private static void writeSecret(Path path, String value) throws IOException {
		Files.createFile(path);
		if (Files.getFileStore(path).supportsFileAttributeView("posix")) {
			Files.setPosixFilePermissions(path, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
		}
		Files.writeString(path, value, StandardCharsets.UTF_8);
	}

	@Test
	@Timeout(45)
	void testDatabaseFailureStopsStartupBeforeMqttOrHttpAcceptConnections() throws Exception {
		Path log = workingDirectory.resolve("database-failure.log");
		ProcessBuilder builder = new ProcessBuilder(
				Path.of(System.getProperty("java.home"), "bin", "java").toString(),
				"-jar", Path.of(System.getProperty("application.jar")).toAbsolutePath().toString(),
				"--spring.config.location=classpath:/application.yml",
				"--server.address=127.0.0.1", "--server.port=0",
				"--mqtt.broker.host=127.0.0.1", "--mqtt.broker.port=0",
				"--spring.datasource.url=jdbc:mariadb://127.0.0.1:1/unavailable?connectTimeout=1000",
				"--spring.datasource.username=unavailable", "--spring.datasource.password=unavailable",
				"--spring.datasource.hikari.connection-timeout=1000")
				.directory(workingDirectory.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
		isolateEnvironment(builder);
		Process application = builder.start();
		try {
			assertTrue(application.waitFor(30, TimeUnit.SECONDS), () -> readLog(log));
			assertTrue(application.exitValue() != 0, () -> readLog(log));
			assertTrue(readLog(log).contains("APPLICATION FAILED") || readLog(log).contains("Application run failed"),
					() -> readLog(log));
			assertFalse(readLog(log).contains("Server bound to host="), () -> readLog(log));
			assertFalse(readLog(log).contains("Tomcat started on port"), () -> readLog(log));
		} finally {
			application.destroyForcibly();
			application.waitFor(5, TimeUnit.SECONDS);
		}
	}

	private static void isolateEnvironment(ProcessBuilder builder) {
		// Keep developer/CI configuration and credentials out of this child application.
		builder.environment().keySet().removeIf(key -> key.startsWith("SPRING_")
				|| key.startsWith("BOOTSTRAP_")
				|| key.startsWith("DB_") || key.startsWith("MQTT_") || key.startsWith("CAMEL_")
				|| key.startsWith("SERVER_") || key.startsWith("LOGGING_")
				|| key.equals("JAVA_TOOL_OPTIONS") || key.equals("JDK_JAVA_OPTIONS")
				|| key.equals("_JAVA_OPTIONS"));
		// Also stay on loopback if argument forwarding regresses.
		builder.environment().put("SERVER_ADDRESS", "127.0.0.1");
		builder.environment().put("MQTT_BROKER_HOST", "127.0.0.1");
	}

	private static int availablePort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
			return socket.getLocalPort();
		}
	}

	private static void awaitLog(Process application, Path log, String text) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
		while (application.isAlive() && System.nanoTime() < deadline) {
			if (readLog(log).contains(text)) {
				return;
			}
			Thread.sleep(100);
		}
		assertTrue(readLog(log).contains(text), () -> "Missing log entry: " + text + "\n" + readLog(log));
	}

	private static String readLog(Path log) {
		try {
			return Files.readString(log);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
