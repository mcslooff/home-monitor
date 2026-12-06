package nl.tufa.poc.bme680.measurement.infrastructure;

import java.time.Duration;

import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nl.tufa.poc.bme680.measurement.application.StoreMeasurement;

/** Context-close events precede lifecycle stop and datasource destruction. */
@Slf4j
@Component
@RequiredArgsConstructor
public class MeasurementShutdown {
	private final StoreMeasurement storage;

	@EventListener(ContextClosedEvent.class)
	public void stop() {
		storage.stopAdmission();
		try {
			boolean drained = storage.awaitDrained(Duration.ofSeconds(30));
			if (drained) {
				log.info("Measurement shutdown drained=true pending=0");
			} else {
				log.warn("Measurement shutdown drained=false pending={}; unfinished work has no confirmed storage outcome",
						storage.activeCalls());
			}
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			log.warn("Measurement shutdown interrupted pending={}; unfinished work has no confirmed storage outcome",
					storage.activeCalls());
		}
	}
}
