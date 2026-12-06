package com.stratai.gym.saas.isolation

import com.stratai.gym.saas.shared.TenantContextHolder

/**
 * One entry per OpenAPI operationId. Every PR that adds an operation must add its case here;
 * the coverage test fails otherwise.
 */
object IsolationRegistry {

    val cases: Map<String, IsolationCase> = mapOf(
        "getMe" to IsolationCase.Exempt("returns only the caller's own principal; it takes no tenant-scoped id"),
    )

    /** Cases against the test-only tenant table; they keep the harness itself honest. */
    val probeCases: Map<String, IsolationCase.Covered> = mapOf(
        "probe.readOtherGymRowById" to IsolationCase.Covered { gyms ->
            TenantContextHolder.with(gyms.a) { gyms.probes.lookup(gyms.probeB) }
        },
        "probe.readOtherGymRowByIdReversed" to IsolationCase.Covered { gyms ->
            TenantContextHolder.with(gyms.b) { gyms.probes.lookup(gyms.probeA) }
        },
    )

    val allCovered: Map<String, IsolationCase.Covered> =
        cases.filterValues { it is IsolationCase.Covered }.mapValues { it.value as IsolationCase.Covered } + probeCases
}
