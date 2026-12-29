package nl.tufa.poc.bme680.remeha.infrastructure;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.springframework.context.SmartLifecycle;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.remeha.application.RemehaCollector;

/** Dedicated, constant-size supervision loop; no HTTP jobs queued while disabled or catching up after downtime. */
@RequiredArgsConstructor
public final class RemehaCollectionWorker implements SmartLifecycle {
	private final RemehaCollector collector;
	private volatile ScheduledExecutorService executor;

	@Override
	public synchronized void start() {
		if (executor != null || !collector.available()) {
			return;
		}
		executor = Executors.newSingleThreadScheduledExecutor(task -> {
			var thread = new Thread(task, "remeha-collection");
			thread.setDaemon(true);
			return thread;
		});
		executor.scheduleWithFixedDelay(collector::runOnce, 5, 5, TimeUnit.SECONDS);
	}

	@Override
	public synchronized void stop() {
		collector.close();
		if (executor == null) {
			return;
		}
		executor.shutdownNow();
		try {
			if (executor.awaitTermination(20, TimeUnit.SECONDS)) {
				executor = null;
			}
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}

	@Override
	public boolean isRunning() {
		var current = executor;
		return current != null && !current.isShutdown();
	}
}
