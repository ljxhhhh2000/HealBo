package com.healbo.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.core.importer.ImportOption.Predefined.DO_NOT_INCLUDE_TESTS;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.domain.JavaClasses;
import org.junit.jupiter.api.Test;

class ModuleDependencyTest {
    private final JavaClasses classes = new ClassFileImporter()
        .withImportOption(DO_NOT_INCLUDE_TESTS)
        .importPackages("com.healbo");

    @Test
    void identityDoesNotDependOnHospitalOrCommonWebModules() {
        noClasses()
            .that().resideInAPackage("com.healbo.identity..")
            .should().dependOnClassesThat().resideInAPackage("com.healbo.hospital..")
            .check(classes);
    }

    @Test
    void commonDoesNotDependOnDomainModules() {
        noClasses()
            .that().resideInAPackage("com.healbo.common..")
            .should().dependOnClassesThat().resideInAnyPackage(
                "com.healbo.identity..",
                "com.healbo.hospital..",
                "com.healbo.bootstrap.."
            )
            .check(classes);
    }
}
