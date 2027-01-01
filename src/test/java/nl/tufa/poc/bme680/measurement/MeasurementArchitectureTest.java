package nl.tufa.poc.bme680.measurement;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import org.junit.jupiter.api.Test;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

class MeasurementArchitectureTest {
	@Test
	void testMeasurementDomainAndRepositoryPortDependOnlyOnJavaAndTheirDomain() {
		var domain = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.measurement.domain");
		var allowed = JavaClass.Predicates.resideInAnyPackage("java..", "nl.tufa.poc.bme680.measurement.domain..")
				.or(DescribedPredicate.describe("Lombok generated-code marker",
						(JavaClass dependency) -> dependency.getName().equals("lombok.Generated")));
		classes().should().onlyDependOnClassesThat(allowed).check(domain);
	}

	@Test
	void testIngestionDoesNotDependOnPersistenceImplementation() {
		var ingestion = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.services", "nl.tufa.poc.bme680.routes",
						"nl.tufa.poc.bme680.controller");
		noClasses().should().dependOnClassesThat()
				.resideInAnyPackage("nl.tufa.poc.bme680.measurement.infrastructure.persistence..").check(ingestion);
	}

	@Test
	void testApplicationDoesNotDependOnSpringPersistenceOrWeb() {
		var application = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.measurement.application", "nl.tufa.poc.bme680.dashboard.application");
		var allowed = JavaClass.Predicates.resideInAnyPackage("java..",
				"nl.tufa.poc.bme680.measurement.application..", "nl.tufa.poc.bme680.measurement.domain..",
				"nl.tufa.poc.bme680.dashboard.application..", "nl.tufa.poc.bme680.dashboard.domain..",
				"nl.tufa.poc.bme680.weather.domain..")
				.or(DescribedPredicate.describe("Lombok generated-code marker",
						(JavaClass dependency) -> dependency.getName().equals("lombok.Generated")));
		classes().should().onlyDependOnClassesThat(allowed).check(application);
	}
}
