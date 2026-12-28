package nl.tufa.poc.bme680.remeha;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import org.junit.jupiter.api.Test;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

class RemehaArchitectureTest {
	@Test
	void testAuthenticationApplicationDependsOnlyOnJavaAndRemehaContracts() {
		var application = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.remeha.application");
		var allowed = JavaClass.Predicates.resideInAnyPackage("java..", "nl.tufa.poc.bme680.remeha.application..",
				"nl.tufa.poc.bme680.remeha.domain..")
				.or(DescribedPredicate.describe("Lombok generated-code marker",
						(JavaClass dependency) -> dependency.getName().equals("lombok.Generated")));
		classes().should().onlyDependOnClassesThat(allowed).check(application);
	}

	@Test
	void testDomainRemainsIndependentOfParserAndFrameworks() {
		var domain = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.remeha.domain");
		var allowed = JavaClass.Predicates.resideInAnyPackage("java..", "nl.tufa.poc.bme680.remeha.domain..")
				.or(DescribedPredicate.describe("Lombok generated-code marker",
						(JavaClass dependency) -> dependency.getName().equals("lombok.Generated")));
		classes().should().onlyDependOnClassesThat(allowed).check(domain);
	}

	@Test
	void testExistingIngestionAndIdentityRemainIndependentOfRemeha() {
		var existing = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.measurement", "nl.tufa.poc.bme680.weather",
						"nl.tufa.poc.bme680.identity", "nl.tufa.poc.bme680.routes",
						"nl.tufa.poc.bme680.services", "nl.tufa.poc.bme680.controller");
		noClasses().should().dependOnClassesThat().resideInAnyPackage("nl.tufa.poc.bme680.remeha..").check(existing);
	}
}
