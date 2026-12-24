package nl.tufa.poc.bme680.identity;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import org.junit.jupiter.api.Test;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

class IdentityArchitectureTest {
	@Test
	void testDomainModelsAndRepositoryPortsDependOnlyOnTheDomainAndJava() {
		var domain = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.identity.domain");
		classes().should().onlyDependOnClassesThat()
				.resideInAnyPackage("java..", "nl.tufa.poc.bme680.identity.domain..", "lombok")
				.check(domain);
	}

	@Test
	void testApplicationUseCasesDoNotDependOnSpringOrPersistenceOrWeb() {
		var application = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.identity.application");
		classes().should().onlyDependOnClassesThat()
				.resideInAnyPackage("java..", "nl.tufa.poc.bme680.identity.domain..",
						"nl.tufa.poc.bme680.identity.application..", "lombok")
				.check(application);
	}
}
