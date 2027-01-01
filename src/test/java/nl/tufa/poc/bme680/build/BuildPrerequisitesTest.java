package nl.tufa.poc.bme680.build;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;

class BuildPrerequisitesTest {
	@Test
	void testSupportedLinuxArchitecturesAndMinimumToolchain() {
		for (String architecture : java.util.List.of("amd64", "aarch64")) {
			assertDoesNotThrow(() -> BuildPrerequisites.requireSupportedRuntime("Linux", architecture, 21, "3.9.9"));
			assertDoesNotThrow(() -> BuildPrerequisites.requireSupportedRuntime("Linux", architecture, 21, "4.0.0"));
		}
		assertThrows(IllegalStateException.class, () -> BuildPrerequisites.requireSupportedRuntime("Linux", "aarch64", 21, "3.9.8"));
		assertThrows(IllegalStateException.class, () -> BuildPrerequisites.requireSupportedRuntime("Linux", "aarch64", 17, "3.9.9"));
		assertThrows(IllegalStateException.class, () -> BuildPrerequisites.requireSupportedRuntime("Windows", "amd64", 21, "3.9.9"));
	}

	@Test
	void testExternalDatabaseCannotBeMistakenForFullVerification() {
		assertDoesNotThrow(() -> BuildPrerequisites.rejectExternalDatabase(Map.of()));
		assertThrows(IllegalStateException.class,
				() -> BuildPrerequisites.rejectExternalDatabase(Map.of("TEST_DATABASE_URL", "dedicated-test-database")));
		assertThrows(IllegalStateException.class,
				() -> BuildPrerequisites.rejectExternalDatabase(Map.of("TEST_DATABASE_PASSWORD", "")));
		assertThrows(IllegalStateException.class,
				() -> BuildPrerequisites.rejectExternalDatabase(Map.of("TEST_MIGRATION_DATABASE_URL", "dedicated-migration-database")));
	}
}
