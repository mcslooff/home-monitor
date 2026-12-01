package nl.tufa.poc.bme680.measurement;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import org.junit.jupiter.api.Test;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

class MeasurementArchitectureTest {
	@Test
	void testMeasurementDomainAndRepositoryPortDependOnlyOnJavaAndTheirDomain() {
		var domain = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.measurement.domain");
		classes().should().onlyDependOnClassesThat()
				.resideInAnyPackage("java..", "nl.tufa.poc.bme680.measurement.domain..").check(domain);
	}

	@Test
	void testStorageCapabilityDoesNotWireExistingIngestionToPersistence() {
		var ingestion = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.services", "nl.tufa.poc.bme680.routes",
						"nl.tufa.poc.bme680.controller");
		noClasses().should().dependOnClassesThat()
				.resideInAnyPackage("nl.tufa.poc.bme680.measurement.domain.port..",
						"nl.tufa.poc.bme680.measurement.infrastructure.persistence..").check(ingestion);
	}

	@Test
	void testApplicationTimePolicyDoesNotDependOnSpringPersistenceOrWeb() {
		var application = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.measurement.application");
		classes().should().onlyDependOnClassesThat().resideInAnyPackage("java..",
				"nl.tufa.poc.bme680.measurement.application..", "nl.tufa.poc.bme680.measurement.domain..").check(application);
	}
}
