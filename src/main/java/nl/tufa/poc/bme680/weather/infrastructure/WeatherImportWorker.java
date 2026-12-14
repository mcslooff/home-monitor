package nl.tufa.poc.bme680.weather.infrastructure;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.springframework.context.SmartLifecycle;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.weather.application.WeatherImporter;

/** Dedicated worker; no shared Camel/scheduler/ingestion thread and no growing task queue. */
@RequiredArgsConstructor
public final class WeatherImportWorker implements SmartLifecycle {
	private final WeatherImporter importer;
	private volatile ScheduledExecutorService executor;

	@Override
	public synchronized void start() {
		if (executor != null) {
			return;
		}
		executor = Executors.newSingleThreadScheduledExecutor(task -> {
			var thread = new Thread(task, "knmi-import");
			thread.setDaemon(true);
			return thread;
		});
		executor.scheduleWithFixedDelay(importer::runOnce, 15, 15, TimeUnit.SECONDS);
	}

	@Override
	public synchronized void stop() {
		if (executor == null) {
			return;
		}
		executor.shutdownNow();
		try {
			if (executor.awaitTermination(30, TimeUnit.SECONDS)) {
				executor = null;
			}
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

	@Override
	public boolean isRunning() {
		var current = executor;
		return current != null && !current.isShutdown();
	}
}
