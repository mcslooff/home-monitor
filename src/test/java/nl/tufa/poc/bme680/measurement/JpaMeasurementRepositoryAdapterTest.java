package nl.tufa.poc.bme680.measurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.argThat;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import java.time.Duration;
import java.time.Instant;

import nl.tufa.poc.bme680.measurement.application.MeasurementTimePolicy;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.StoreResult;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.JpaMeasurementRepositoryAdapter;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.SpringDataMeasurementRepository;

class JpaMeasurementRepositoryAdapterTest {
	@Test
	void testStoredResultRequiresSuccessfulCommit() {
		var rows = mock(SpringDataMeasurementRepository.class);
		var transactions = mock(PlatformTransactionManager.class);
		var status = new SimpleTransactionStatus();
		when(transactions.getTransaction(any())).thenReturn(status);
		var adapter = new JpaMeasurementRepositoryAdapter(rows, transactions, timePolicy());
		assertEquals(StoreResult.STORED, adapter.store(MeasurementSamples.reading("living-room")));
		verify(transactions).commit(status);
		verify(transactions).getTransaction(argThat(definition -> definition.getTimeout() == 2
				&& definition.getPropagationBehavior() == org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW));

		var failure = new TransactionSystemException("test commit failure");
		doThrow(failure).when(transactions).commit(status);
		assertSame(failure, assertThrows(TransactionSystemException.class,
				() -> adapter.store(MeasurementSamples.reading("living-room"))));
	}

	@Test
	void testUnrelatedIntegrityFailureIsNotClassifiedAsDuplicate() {
		var rows = mock(SpringDataMeasurementRepository.class);
		var transactions = mock(PlatformTransactionManager.class);
		when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		var failure = new DataIntegrityViolationException("test required-column failure");
		when(rows.saveAndFlush(any())).thenThrow(failure);
		var adapter = new JpaMeasurementRepositoryAdapter(rows, transactions, timePolicy());
		assertSame(failure, assertThrows(DataIntegrityViolationException.class,
				() -> adapter.store(MeasurementSamples.reading("living-room"))));
	}

	private static MeasurementTimePolicy timePolicy() {
		return new MeasurementTimePolicy(Instant.parse("2020-01-01T00:00:00Z"), Duration.ofMinutes(1));
	}
}
