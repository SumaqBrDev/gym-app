package com.stratai.gym.saas.isolation

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class IsolationCoverageTest {

    private val exempt = IsolationCase.Exempt("not tenant scoped")

    @Test
    fun `an operation without an isolation case is reported as missing`() {
        val report = IsolationCoverage.check(setOf("getMe", "listMembers"), mapOf("getMe" to exempt))

        assertEquals(setOf("listMembers"), report.missing)
        assertTrue(!report.complete)
    }

    @Test
    fun `a registry that covers every operation is complete`() {
        val report = IsolationCoverage.check(setOf("getMe"), mapOf("getMe" to exempt))

        assertTrue(report.missing.isEmpty() && report.stale.isEmpty())
        assertTrue(report.complete)
    }

    @Test
    fun `a case for an operation that left the contract is reported as stale`() {
        val report = IsolationCoverage.check(setOf("getMe"), mapOf("getMe" to exempt, "removedOp" to exempt))

        assertEquals(setOf("removedOp"), report.stale)
        assertTrue(!report.complete)
    }

    @Test
    fun `operation ids are read from the OpenAPI contract`() {
        assertTrue("getMe" in OpenApiOperations.read(Path.of("../contracts/openapi/openapi.yaml")))
    }

    @Test
    fun `every http method of every path counts as an operation`(@TempDir dir: Path) {
        val spec = Files.writeString(
            dir.resolve("spec.yaml"),
            """
            openapi: 3.1.0
            paths:
              /members:
                parameters: []
                get: { operationId: listMembers }
                post: { operationId: createMember }
              /members/{id}:
                delete: { operationId: deleteMember }
            """.trimIndent(),
        )

        assertEquals(setOf("listMembers", "createMember", "deleteMember"), OpenApiOperations.read(spec))
    }

    @Test
    fun `only a 404 NOT_FOUND problem counts as isolated`() {
        assertEquals(IsolationOutcome.NotFound, IsolationOutcome.fromProblem(404, "NOT_FOUND"))
        assertTrue(IsolationOutcome.fromProblem(404, "SOMETHING_ELSE") is IsolationOutcome.Leaked)
        assertTrue(IsolationOutcome.fromProblem(403, "FORBIDDEN") is IsolationOutcome.Leaked)
        assertTrue(IsolationOutcome.fromProblem(200, null) is IsolationOutcome.Leaked)
    }

    @Test
    fun `only operations that take no tenant input may be exempt, and each says why`() {
        val exempt = IsolationRegistry.cases.filterValues { it is IsolationCase.Exempt }.mapValues { it.value as IsolationCase.Exempt }

        assertEquals(setOf("getMe", "changeMyPassword"), exempt.keys, "a new exemption must be reviewed: update this allow-list on purpose")
        assertTrue(exempt.values.all { it.reason.length >= MIN_REASON_LENGTH }, "every exemption needs a real reason")
    }

    @Test
    fun `the committed contract is fully covered by the registry`() {
        val report = IsolationCoverage.check(OpenApiOperations.read(Path.of("../contracts/openapi/openapi.yaml")), IsolationRegistry.cases)

        assertTrue(report.complete, "missing: ${report.missing}; stale: ${report.stale}")
    }

    private companion object {
        const val MIN_REASON_LENGTH = 30
    }
}
