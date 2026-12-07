package com.stratai.gym.saas.architecture

import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.junit.AnalyzeClasses
import com.tngtech.archunit.junit.ArchTest
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses

/** Hexagonal rule: domain packages stay free of framework and persistence types. */
@AnalyzeClasses(packages = ["com.stratai.gym.saas"], importOptions = [ImportOption.DoNotIncludeTests::class])
class DomainPurityTest {

    @ArchTest
    val domainDoesNotDependOnFrameworks: ArchRule = noClasses()
        .that().resideInAPackage("..domain..")
        .should().dependOnClassesThat().resideInAnyPackage(
            "org.springframework..",
            "jakarta.persistence..",
            "org.hibernate..",
        )
        .allowEmptyShould(true)
}
