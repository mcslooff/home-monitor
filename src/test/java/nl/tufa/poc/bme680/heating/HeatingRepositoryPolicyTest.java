package nl.tufa.poc.bme680.heating;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import nl.tufa.poc.bme680.heating.domain.model.AnalysisWindow;
import nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository.Status;
import nl.tufa.poc.bme680.remeha.infrastructure.persistence.JdbcHeatingAnalysisRepository;

class HeatingRepositoryPolicyTest {
	@Test
	void testByteAdmissionRejectsBeforeAnyPayloadReadAndRetainsReadOnlySnapshotTimeout() throws Exception {
		var jdbc = mock(JdbcTemplate.class);
		var transactions = mock(PlatformTransactionManager.class);
		when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenAnswer(invocation -> {
			RowMapper<?> mapper = invocation.getArgument(1);
			var headers = new ArrayList<Object>();
			for (int i = 0; i < 9; i++) {
				var row = mock(ResultSet.class);
				when(row.getLong(1)).thenReturn(100L + i);
				when(row.getInt(2)).thenReturn(0);
				when(row.getInt(3)).thenReturn(4 * 1024 * 1024);
				headers.add(mapper.mapRow(row, i));
			}
			return headers;
		});
		var repository = new JdbcHeatingAnalysisRepository(jdbc, transactions);
		var room = repository.room("fixture-source", null, new AnalysisWindow(Instant.ofEpochSecond(1), Instant.ofEpochSecond(1000)));
		assertEquals(Status.BYTE_LIMIT, room.temperature().status());
		assertEquals(0, room.temperature().points().size());
		verify(jdbc, never()).query(anyString(), any(RowCallbackHandler.class), any(Object[].class));
		var definition = ArgumentCaptor.forClass(TransactionDefinition.class);
		verify(transactions).getTransaction(definition.capture());
		assertEquals(5, definition.getValue().getTimeout());
		assertEquals(true, definition.getValue().isReadOnly());
		assertEquals(TransactionDefinition.ISOLATION_REPEATABLE_READ, definition.getValue().getIsolationLevel());
	}
}
