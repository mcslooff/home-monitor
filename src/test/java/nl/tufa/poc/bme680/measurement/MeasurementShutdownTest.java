package nl.tufa.poc.bme680.measurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import nl.tufa.poc.bme680.measurement.application.MeasurementStorageException;
import nl.tufa.poc.bme680.measurement.application.MeasurementStorageException.Reason;
import nl.tufa.poc.bme680.measurement.application.StoreMeasurement;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.StoreResult;
import nl.tufa.poc.bme680.measurement.infrastructure.MeasurementShutdown;

class MeasurementShutdownTest {
	@Test
	@Timeout(15)
	void testContextCloseStopsAdmissionAndDrainsBeforeDestroyingDatabaseResources() throws Exception {
		var rows = mock(MeasurementRepository.class);
		var entered = new CountDownLatch(1);
		var finish = new CountDownLatch(1);
		var stoppedAdmission = new CountDownLatch(1);
		var destroyed = new AtomicBoolean();
		when(rows.store(any())).thenAnswer(invocation -> {
			entered.countDown();
			assertTrue(finish.await(5, TimeUnit.SECONDS));
			assertFalse(destroyed.get(), "Database resources must stay available through commit");
			return StoreResult.STORED;
		});
		var storage = spy(new StoreMeasurement(rows));
		doAnswer(invocation -> {
			invocation.callRealMethod();
			stoppedAdmission.countDown();
			return null;
		}).when(storage).stopAdmission();
		try (var context = new AnnotationConfigApplicationContext()) {
			context.registerBean(StoreMeasurement.class, () -> storage);
			context.registerBean(MeasurementShutdown.class);
			context.registerBean("databaseResource", DisposableBean.class, () -> () -> destroyed.set(true));
			context.refresh();
			try (var executor = Executors.newFixedThreadPool(2)) {
				var call = executor.submit(() -> storage.store(MeasurementSamples.reading("room")));
				try {
					assertTrue(entered.await(5, TimeUnit.SECONDS));
					var closing = executor.submit(context::close);
					assertTrue(stoppedAdmission.await(5, TimeUnit.SECONDS));
					assertFalse(closing.isDone());
					assertFalse(destroyed.get());
					assertEquals(Reason.STOPPING, assertThrows(MeasurementStorageException.class,
							() -> storage.store(MeasurementSamples.reading("room"))).getReason());
					finish.countDown();
					assertEquals(StoreResult.STORED, call.get(5, TimeUnit.SECONDS));
					closing.get(5, TimeUnit.SECONDS);
				} finally {
					finish.countDown();
				}
			}
			assertTrue(destroyed.get());
		}
	}
}
