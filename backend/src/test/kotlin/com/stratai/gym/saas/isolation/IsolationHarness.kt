package com.stratai.gym.saas.isolation

import java.nio.file.Path
import org.springframework.beans.factory.config.YamlMapFactoryBean
import org.springframework.core.io.FileSystemResource

/** What gym A's principal observed after targeting a resource of gym B. */
sealed interface IsolationOutcome {
    data object NotFound : IsolationOutcome

    data class Leaked(val detail: String) : IsolationOutcome

    companion object {
        /** Maps an HTTP problem response to an outcome; only 404 `NOT_FOUND` proves isolation. */
        fun fromProblem(status: Int, code: String?): IsolationOutcome =
            if (status == 404 && code == "NOT_FOUND") NotFound else Leaked("HTTP $status code=$code")
    }
}

/** How one OpenAPI operation proves tenant isolation, or why it does not need to. */
sealed interface IsolationCase {
    /** Runs the operation as gym A against gym B's resources. */
    fun interface Covered : IsolationCase {
        fun attempt(gyms: SeededGyms): IsolationOutcome
    }

    /** The operation takes no tenant-scoped input; the reason is mandatory and reviewed. */
    data class Exempt(val reason: String) : IsolationCase
}

data class CoverageReport(val missing: Set<String>, val stale: Set<String>) {
    val complete: Boolean get() = missing.isEmpty() && stale.isEmpty()
}

object IsolationCoverage {
    /** Compares the contract's operation ids with the registered cases, in both directions. */
    fun check(operations: Set<String>, cases: Map<String, IsolationCase>): CoverageReport =
        CoverageReport(missing = operations - cases.keys, stale = cases.keys - operations)
}

object OpenApiOperations {
    private val httpMethods = setOf("get", "put", "post", "delete", "options", "head", "patch", "trace")

    /** Reads every `operationId` declared under `paths` of an OpenAPI document. */
    fun read(spec: Path): Set<String> {
        val document = YamlMapFactoryBean().apply {
            setResources(FileSystemResource(spec))
            afterPropertiesSet()
        }.getObject().orEmpty()
        val paths = document["paths"] as? Map<*, *> ?: return emptySet()
        return paths.values.filterIsInstance<Map<*, *>>().flatMap { item ->
            item.filterKeys { it in httpMethods }.values.mapNotNull { (it as? Map<*, *>)?.get("operationId") as? String }
        }.toSet()
    }
}
