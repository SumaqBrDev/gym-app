package com.stratai.gym.saas.architecture

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.junit.AnalyzeClasses
import com.tngtech.archunit.junit.ArchTest
import com.tngtech.archunit.lang.ArchRule
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/**
 * Row level security needs a transaction on every database path (design D3), so a web adapter must
 * only reach `@Transactional` use cases. The rule factory is proven against fixtures first; the
 * real-code rule then guards the production packages as adapters appear.
 */
@AnalyzeClasses(packages = ["com.stratai.gym.saas"], importOptions = [ImportOption.DoNotIncludeTests::class])
class WebAdapterRulesTest {

    private val rule = WebAdapterRules.callOnlyTransactionalUseCases()

    private fun fixtures(name: String) =
        ClassFileImporter().importPackages("com.stratai.gym.saas.architecture.fixtures.$name")

    @Test
    fun `adapter calling class-level and method-level transactional use cases is compliant`() {
        rule.check(fixtures("compliant"))
    }

    @Test
    fun `adapter calling a use case without transactional is a violation naming the method`() {
        val failure = assertFailsWith<AssertionError> { rule.check(fixtures("violating")) }

        assertTrue(failure.message.orEmpty().contains("UnsafeUseCase.run"), failure.message)
    }

    @Test
    fun `adapter calling a non transactional method of a partly annotated use case is a violation`() {
        val failure = assertFailsWith<AssertionError> { rule.check(fixtures("violating")) }

        assertTrue(failure.message.orEmpty().contains("MixedUseCase.unannotated"), failure.message)
        assertTrue(!failure.message.orEmpty().contains("MixedUseCase.annotated"), failure.message)
    }

    @Test
    fun `adapter calling a port whose implementation is not transactional is a violation`() {
        val failure = assertFailsWith<AssertionError> { rule.check(fixtures("violating")) }

        assertTrue(failure.message.orEmpty().contains("FarewellPort.farewell"), failure.message)
    }

    @Test
    fun `adapter calling a port with one non transactional implementation among several is a violation`() {
        val failure = assertFailsWith<AssertionError> { rule.check(fixtures("violating")) }

        assertTrue(failure.message.orEmpty().contains("SplitPort.split"), failure.message)
    }

    @Test
    fun `propagations that never open a transaction do not satisfy the rule`() {
        val failure = assertFailsWith<AssertionError> { rule.check(fixtures("violating")) }
        val message = failure.message.orEmpty()

        assertTrue(message.contains("MandatoryUseCase.mandatory"), message)
        assertTrue(message.contains("MandatoryUseCase.never"), message)
        assertTrue(message.contains("MandatoryUseCase.notSupported"), message)
    }

    @Test
    fun `the coordinator marker excuses NOT_SUPPORTED only, and NOT_SUPPORTED needs the marker`() {
        val message = assertFailsWith<AssertionError> { rule.check(fixtures("violating")) }.message.orEmpty()

        assertTrue(message.contains("MarkedMandatoryUseCase.run"), message)
        assertTrue(message.contains("MarkedWithoutTransactionUseCase.run"), message)
        assertTrue(message.contains("UnmarkedCoordinatorUseCase.run"), message)
    }

    @Test
    fun `a use case port without any implementation is a violation`() {
        val failure = assertFailsWith<AssertionError> { rule.check(fixtures("violating")) }

        assertTrue(failure.message.orEmpty().contains("OrphanPort.orphan"), failure.message)
    }

    @ArchTest
    val webAdaptersCallOnlyTransactionalUseCases: ArchRule = WebAdapterRules.callOnlyTransactionalUseCases()
}
