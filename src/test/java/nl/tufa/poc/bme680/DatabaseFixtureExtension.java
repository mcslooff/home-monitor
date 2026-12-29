package nl.tufa.poc.bme680;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.testcontainers.mariadb.MariaDBContainer;
import org.testcontainers.utility.MountableFile;

/** One server per JUnit run, separate databases per class, never reused across builds. */
public class DatabaseFixtureExtension implements ParameterResolver {
	private static final ExtensionContext.Namespace NAMESPACE = ExtensionContext.Namespace.create(DatabaseFixtureExtension.class);

	@Override
	public boolean supportsParameter(ParameterContext parameter, ExtensionContext context) {
		return parameter.getParameter().getType() == DatabaseFixture.class;
	}

	@Override
	public Object resolveParameter(ParameterContext parameter, ExtensionContext context) {
		boolean migration = parameter.isAnnotated(Migration.class);
		if (configured("TEST_DATABASE_URL") || migration && configured("TEST_MIGRATION_DATABASE_URL")) {
			return migration ? DatabaseFixture.openMigrationDatabase() : DatabaseFixture.open();
		}
		var server = context.getRoot().getStore(NAMESPACE).computeIfAbsent(
				SharedServer.class, key -> new SharedServer(), SharedServer.class);
		return DatabaseFixture.shared(server.container, context.getRequiredTestClass().getSimpleName().toLowerCase(Locale.ROOT));
	}

	private static boolean configured(String name) {
		String value = System.getenv(name);
		return value != null && !value.isBlank();
	}

	@Retention(RetentionPolicy.RUNTIME)
	@Target(ElementType.PARAMETER)
	public @interface Migration {
	}

	/** JUnit closes root-store AutoCloseable resources even when tests fail. */
	private static final class SharedServer implements AutoCloseable {
		private final MariaDBContainer container;

		private SharedServer() {
			container = TestContainerResources.limited(new MariaDBContainer("mariadb:11.8")
					.withDatabaseName("test").withUsername("test").withPassword(UUID.randomUUID().toString())
					.withCopyFileToContainer(MountableFile.forClasspathResource("db/test/shared-databases.sql"),
							"/docker-entrypoint-initdb.d/10-shared-test-databases.sql"));
			try {
				container.start();
				TestContainerResources.verify(container);
			} catch (RuntimeException exception) {
				container.close();
				throw exception;
			}
		}

		@Override
		public void close() {
			container.close();
		}
	}
}
