package nl.tufa.poc.bme680.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CoverageSummaryTest {
	@TempDir Path directory;

	@Test
	void testProjectCountersProduceExistingNumericSchemaIncludingZeroCoverage() throws Exception {
		Path report = write("""
				<?xml version="1.0"?>
				<!DOCTYPE report PUBLIC "-//JACOCO//DTD Report 1.1//EN" "report.dtd">
				<report name="fixture">
				  <package name="nested"><counter type="LINE" covered="99" missed="99"/></package>
				  <counter type="LINE" covered="7" missed="3"/>
				  <counter type="BRANCH" covered="0" missed="0"/>
				  <counter type="METHOD" covered="0" missed="2"/>
				  <counter type="INSTRUCTION" covered="14" missed="6"/>
				</report>
				""");
		Path output = directory.resolve("site/coverage-summary.json");
		CoverageSummary.main(new String[]{report.toString(), output.toString()});
		assertEquals("""
				{"schema":1,"metrics":{"LINE":{"covered":7,"missed":3},"BRANCH":{"covered":0,"missed":0},"METHOD":{"covered":0,"missed":2},"INSTRUCTION":{"covered":14,"missed":6}}}
				""", Files.readString(output));
	}

	@Test
	void testIncompleteReportFailsAndDoesNotLeaveAStaleSummary() throws Exception {
		Path output = directory.resolve("coverage-summary.json");
		Files.writeString(output, "previous report");
		Path report = write("<report><package><counter type=\"LINE\" covered=\"2\" missed=\"0\"/></package></report>");
		assertThrows(IllegalArgumentException.class,
				() -> CoverageSummary.main(new String[]{report.toString(), output.toString()}));
		assertFalse(Files.exists(output));
	}

	@Test
	void testInvalidCountersAreRejected() {
		assertThrows(IllegalArgumentException.class, () -> new CoverageSummary.Counter(-1, 0));
		assertThrows(IllegalArgumentException.class, () -> new CoverageSummary.Counter(0, 1_000_000_001));
	}

	private Path write(String xml) throws Exception {
		Path report = directory.resolve("jacoco.xml");
		Files.writeString(report, xml);
		return report;
	}
}
