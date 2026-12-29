package nl.tufa.poc.bme680;

import java.util.Map;

import javax.sql.DataSource;

import org.apache.camel.spring.boot.CamelAutoConfiguration;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.testcontainers.mariadb.MariaDBContainer;

import nl.tufa.poc.bme680.identity.infrastructure.persistence.HttpUserEntity;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.SpringDataHttpUserRepository;

/**
 * Uses a disposable container by default. An explicitly supplied, dedicated test
 * database allows verification on machines without a Docker-compatible socket.
 */
public final class DatabaseFixture implements AutoCloseable {

	private final MariaDBContainer container;
	private final String url;
	private final String username;
	private final String password;
	private final boolean ownsContainer;

	private DatabaseFixture(MariaDBContainer container, String url, String username, String password) {
		this(container, url, username, password, container != null);
	}

	private DatabaseFixture(MariaDBContainer container, String url, String username, String password, boolean ownsContainer) {
		this.container = container;
		this.url = url;
		this.username = username;
		this.password = password;
		this.ownsContainer = ownsContainer;
	}

	/** Dedicated server for tests that deliberately interrupt the database. */
	public static DatabaseFixture open() {
		String externalUrl = System.getenv("TEST_DATABASE_URL");
		if (externalUrl != null && !externalUrl.isBlank()) {
			return new DatabaseFixture(null, externalUrl,
					requiredEnvironment("TEST_DATABASE_USERNAME"), requiredEnvironment("TEST_DATABASE_PASSWORD"));
		}
		MariaDBContainer container = TestContainerResources.limited(new MariaDBContainer("mariadb:11.8"));
		try {
			container.start();
			TestContainerResources.verify(container);
			return new DatabaseFixture(container, container.getJdbcUrl(),
					container.getUsername(), container.getPassword());
		} catch (RuntimeException e) {
			container.close();
			throw e;
		}
	}

	/** Borrow a class-specific database; only the JUnit root resource owns the server. */
	static DatabaseFixture shared(MariaDBContainer container, String database) {
		if (!database.matches("[a-z][a-z0-9_]{0,63}")) {
			throw new IllegalArgumentException("Invalid test database name");
		}
		String url = container.getJdbcUrl().replaceFirst(
				"/" + container.getDatabaseName() + "(?=\\?|$)", "/" + database);
		return new DatabaseFixture(container, url, container.getUsername(), container.getPassword(), false);
	}

	public DataSource dataSource() {
		return new DriverManagerDataSource(url, username, password);
	}

	public boolean isDisposable() {
		return container != null;
	}

	/** Freeze only this fixture's disposable DB to exercise real driver network timeouts. */
	public void pause() {
		if (!ownsContainer) {
			throw new IllegalStateException("Outage tests require their own disposable container");
		}
		var client = org.testcontainers.DockerClientFactory.instance().client();
		// Podman's idle API service may close a keep-alive connection between tests.
		// Reconnect with an idempotent request before the non-idempotent pause POST.
		client.pingCmd().exec();
		client.pauseContainerCmd(container.getContainerId()).exec();
	}

	public void resume() {
		if (!ownsContainer) {
			throw new IllegalStateException("Outage tests require their own disposable container");
		}
		var client = org.testcontainers.DockerClientFactory.instance().client();
		client.pingCmd().exec();
		client.unpauseContainerCmd(container.getContainerId()).exec();
	}

	/** Upgrade tests need an empty database, independent of the shared test store. */
	public static DatabaseFixture openMigrationDatabase() {
		String migrationUrl = System.getenv("TEST_MIGRATION_DATABASE_URL");
		if (migrationUrl != null && !migrationUrl.isBlank()) {
			if (migrationUrl.equals(System.getenv("TEST_DATABASE_URL"))) {
				throw new IllegalStateException("Migration and shared test databases must be different");
			}
			return new DatabaseFixture(null, migrationUrl,
					requiredEnvironment("TEST_DATABASE_USERNAME"), requiredEnvironment("TEST_DATABASE_PASSWORD"));
		}
		if (System.getenv("TEST_DATABASE_URL") != null) {
			throw new IllegalStateException("Supply an empty TEST_MIGRATION_DATABASE_URL for migration tests");
		}
		return open();
	}

	public Flyway flyway() {
		return Flyway.configure().dataSource(dataSource()).cleanDisabled(true).load();
	}

	public Map<String, String> springProperties() {
		return Map.of("spring.datasource.url", url,
				"spring.datasource.username", username, "spring.datasource.password", password);
	}

	public void configure(ProcessBuilder builder) {
		builder.environment().put("DB_URL", url);
		builder.environment().put("DB_USERNAME", username);
		builder.environment().put("DB_PASSWORD", password);
	}

	public void removeHttpTestUser(String username, String password) {
		if (container != null) {
			return; // The owning fixture/JUnit resource removes the disposable database.
		}
		// The packaged process cannot share a transaction with its parent test.
		// Remove only its generated account, after verifying ownership by password.
		try (var context = new SpringApplicationBuilder(CleanupConfiguration.class).web(WebApplicationType.NONE)
				.initializers(application -> TestPropertyValues.of(springProperties()).applyTo(application)).run()) {
			var users = context.getBean(SpringDataHttpUserRepository.class);
			users.findByUsername(username).ifPresent(user -> {
				if (PasswordEncoderFactories.createDelegatingPasswordEncoder().matches(password, user.getPasswordHash())) {
					users.deleteById(user.getId());
				}
			});
		}
	}

	public void removeMqttTestIdentities(String prefix) {
		if (container != null) {
			return;
		}
		try (var context = new SpringApplicationBuilder(CleanupConfiguration.class).web(WebApplicationType.NONE)
				.initializers(application -> TestPropertyValues.of(springProperties()).applyTo(application)).run()) {
			var probes = context.getBean(nl.tufa.poc.bme680.identity.infrastructure.persistence.IdentityConstraintProbeRepository.class);
			probes.deleteGrants(prefix + "%");
			probes.deleteMqttIdentities(prefix + "%");
		}
	}

	@TestConfiguration(proxyBeanMethods = false)
	@EnableAutoConfiguration(exclude = CamelAutoConfiguration.class)
	@EntityScan(basePackageClasses = HttpUserEntity.class)
	@EnableJpaRepositories(basePackageClasses = SpringDataHttpUserRepository.class)
	static class CleanupConfiguration {
	}

	private static String requiredEnvironment(String name) {
		String value = System.getenv(name);
		if (value == null) {
			throw new IllegalStateException(name + " must be supplied with TEST_DATABASE_URL");
		}
		return value;
	}

	@Override
	public void close() {
		if (ownsContainer) {
			container.close();
		}
	}
}
