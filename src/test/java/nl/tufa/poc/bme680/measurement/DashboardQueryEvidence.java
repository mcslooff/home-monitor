package nl.tufa.poc.bme680.measurement;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

import tools.jackson.databind.json.JsonMapper;

/** Numeric/plan evidence only: no payloads, usernames, credentials or live database access. */
final class DashboardQueryEvidence {
	static final int OBSERVATIONS = 20;
	private final LongSupplier statements;
	private final Map<String, Object> serial = new LinkedHashMap<>();
	private final Map<String, Object> mixed = new LinkedHashMap<>();

	DashboardQueryEvidence(LongSupplier statements) {
		this.statements = statements;
	}

	void serial(String label, Integer queryBudget, Runnable operation) {
		long before = statements.getAsLong();
		long first = time(operation);
		long maximumStatements = statements.getAsLong() - before;
		var warm = new ArrayList<Long>();
		for (int index = 0; index < OBSERVATIONS; index++) {
			before = statements.getAsLong();
			warm.add(time(operation));
			maximumStatements = Math.max(maximumStatements, statements.getAsLong() - before);
		}
		if (queryBudget != null) {
			assertTrue(maximumStatements <= queryBudget, "Serial dashboard SQL budget exceeded");
		}
		var result = summary(warm);
		result.put("firstObservedNanos", first);
		result.put("maxStatementsObserved", maximumStatements);
		if (queryBudget != null) {
			result.put("queryBudget", queryBudget);
		}
		serial.put(label, result);
	}

	void mixed(String label, List<Long> observations) {
		mixed.put(label, summary(observations));
	}

	private Map<String, Object> summary(List<Long> observations) {
		assertTrue(observations.size() >= OBSERVATIONS);
		var ordered = observations.stream().sorted().toList();
		long p95 = ordered.get((int) Math.ceil(0.95 * ordered.size()) - 1);
		var result = new LinkedHashMap<String, Object>();
		result.put("observationsNanos", List.copyOf(observations));
		result.put("minimumNanos", ordered.getFirst());
		result.put("p95Nanos", p95);
		result.put("maximumNanos", ordered.getLast());
		result.put("withinReferenceP95OneSecond", p95 <= 1_000_000_000L);
		return result;
	}

	static long time(Runnable operation) {
		long start = System.nanoTime();
		operation.run();
		return System.nanoTime() - start;
	}

	void write(Map<String, Object> fixture) throws IOException {
		var report = new LinkedHashMap<String, Object>();
		report.put("fixture", fixture);
		report.put("environment", Map.of("architecture", System.getProperty("os.arch"),
				"javaVersion", System.getProperty("java.version"), "availableProcessors", Runtime.getRuntime().availableProcessors(),
				"maximumHeapBytes", Runtime.getRuntime().maxMemory()));
		report.put("cacheMeaning", "First observation is not proven cold: fixture seeding/plans can warm database pages; no buffer-pool reset");
		report.put("referenceP95Millis", 1000);
		report.put("serial", serial);
		report.put("twoReadsOneWriteOneIdentityLookup", mixed);
		report.put("mixedSqlCounts", "Not attributed per thread; Hibernate counters are shared");
		var directory = Path.of("target");
		Files.createDirectories(directory);
		Files.writeString(directory.resolve("dashboard-query-evidence.json"), JsonMapper.builder().build().writeValueAsString(report));
	}
}
