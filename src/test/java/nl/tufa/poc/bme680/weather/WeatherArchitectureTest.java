package nl.tufa.poc.bme680.weather;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import org.junit.jupiter.api.Test;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

class WeatherArchitectureTest {
	@Test
	void testWeatherApplicationDependsOnlyOnJavaAndWeatherContracts() {
		var application = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.weather.application");
		var allowed = JavaClass.Predicates.resideInAnyPackage("java..", "nl.tufa.poc.bme680.weather.application..",
				"nl.tufa.poc.bme680.weather.domain..")
				.or(DescribedPredicate.describe("Lombok generated-code marker",
						(JavaClass dependency) -> dependency.getName().equals("lombok.Generated")));
		classes().should().onlyDependOnClassesThat(allowed).check(application);
	}
	@Test
	void testWeatherDomainAndPortDependOnlyOnJavaAndTheirDomain() {
		var domain = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.weather.domain");
		var allowed = JavaClass.Predicates.resideInAnyPackage("java..", "nl.tufa.poc.bme680.weather.domain..")
				.or(DescribedPredicate.describe("Lombok generated-code marker",
						(JavaClass dependency) -> dependency.getName().equals("lombok.Generated")));
		classes().should().onlyDependOnClassesThat(allowed).check(domain);
	}

	@Test
	void testExistingIngestionRemainsIndependentAndDashboardCannotCallWeatherNetworkOrAdapters() {
		var existing = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.measurement",
						"nl.tufa.poc.bme680.routes", "nl.tufa.poc.bme680.services", "nl.tufa.poc.bme680.controller");
		noClasses().should().dependOnClassesThat().resideInAnyPackage("nl.tufa.poc.bme680.weather..").check(existing);
		var dashboard = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.dashboard");
		noClasses().should().dependOnClassesThat().resideInAnyPackage("nl.tufa.poc.bme680.weather.infrastructure..",
				"nl.tufa.poc.bme680.weather.application..").check(dashboard);
		noClasses().should().dependOnClassesThat().haveFullyQualifiedName(
				"nl.tufa.poc.bme680.weather.domain.port.WeatherReadClient").check(dashboard);
	}
}
