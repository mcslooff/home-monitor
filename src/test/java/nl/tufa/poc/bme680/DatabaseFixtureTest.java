package nl.tufa.poc.bme680;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.testcontainers.mariadb.MariaDBContainer;

class DatabaseFixtureTest {
	@Test
	void testSharedDatabasesHaveDistinctUrlsWithoutTransferringServerOwnership() {
		var server = mock(MariaDBContainer.class);
		when(server.getJdbcUrl()).thenReturn("jdbc:mariadb://localhost:1234/test?connectTimeout=1000");
		when(server.getDatabaseName()).thenReturn("test");
		when(server.getUsername()).thenReturn("test");
		when(server.getPassword()).thenReturn("test-only-password");
		var first = DatabaseFixture.shared(server, "identitystoreit");
		var second = DatabaseFixture.shared(server, "measurementstoreit");
		assertEquals("jdbc:mariadb://localhost:1234/identitystoreit?connectTimeout=1000",
				first.springProperties().get("spring.datasource.url"));
		assertEquals("jdbc:mariadb://localhost:1234/measurementstoreit?connectTimeout=1000",
				second.springProperties().get("spring.datasource.url"));
		first.close();
		second.close();
		verify(server, never()).close();
	}

	@Test
	void testBorrowedServerCannotBePausedOrUsedWithInvalidDatabaseNames() {
		var server = mock(MariaDBContainer.class);
		when(server.getJdbcUrl()).thenReturn("jdbc:mariadb://localhost:1234/test");
		when(server.getDatabaseName()).thenReturn("test");
		var fixture = DatabaseFixture.shared(server, "packagedapplicationit");
		assertThrows(IllegalStateException.class, fixture::pause);
		assertThrows(IllegalStateException.class, fixture::resume);
		assertThrows(IllegalArgumentException.class, () -> DatabaseFixture.shared(server, "not/a/database"));
	}
}
