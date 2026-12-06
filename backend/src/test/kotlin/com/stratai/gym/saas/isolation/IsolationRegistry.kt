package com.stratai.gym.saas.isolation

import com.stratai.gym.saas.identity.application.PasswordException
import com.stratai.gym.saas.identity.application.ProvisionResult
import com.stratai.gym.saas.identity.application.ProvisionUserCommand
import com.stratai.gym.saas.identity.application.ProvisioningException
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import java.time.LocalDate
import java.util.UUID

/**
 * One entry per OpenAPI operationId. Every PR that adds an operation must add its case here;
 * the coverage test fails otherwise.
 */
object IsolationRegistry {

    val cases: Map<String, IsolationCase> = mapOf(
        "getMe" to IsolationCase.Exempt("resolves the caller from the verified JWT subject and returns only that user's own profile; it takes no client-supplied id"),
        "changeMyPassword" to IsolationCase.Exempt("changes the password of the caller resolved from the verified JWT subject; it takes no client-supplied id"),
        // The gym of a new user is the caller's tenant, never client input: the only way to aim at another gym is the command itself.
        "createUser" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ProvisioningException.GymMismatch::class.java, leak = "created a user in another gym") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.identity.provision.provision(command(gyms.b.gymId!!, "someone")) }
            }
        },
        "resetUserPassword" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = PasswordException.UserNotFound::class.java, leak = "reset the password of gym B's user") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.identity.resetPassword.resetPassword(gyms.userB) }
            }
        },
    )

    /** Further cases of operations above that are not an operation of their own, so they stay out of the coverage check. */
    private val additionalCases: Map<String, IsolationCase.Covered> = mapOf(
        // A username of gym B must be invisible to gym A: reusing it is allowed and must not reveal a conflict.
        "createUser.usernameOfAnotherGymIsInvisible" to IsolationCase.Covered { gyms ->
            val result = TenantContextHolder.with(gyms.adminA) {
                runCatching { gyms.probes.identity.provision.provision(command(gyms.a.gymId!!, gyms.usernameB)) }
            }
            when {
                result.getOrNull() is ProvisionResult.Created -> IsolationOutcome.NotFound
                else -> IsolationOutcome.Leaked("gym A learned about gym B's username: ${result.exceptionOrNull()?.javaClass?.simpleName}")
            }
        },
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
        cases.filterValues { it is IsolationCase.Covered }.mapValues { it.value as IsolationCase.Covered } + additionalCases + probeCases

    private fun command(gym: com.stratai.gym.saas.shared.GymId, username: String) = ProvisionUserCommand(
        gymId = gym,
        role = Role.TRAINER,
        username = username,
        displayName = "Trainer",
        membershipValidUntil = LocalDate.now().plusDays(30),
        idempotencyKey = UUID.randomUUID().toString(),
    )

    /** [IsolationOutcome.NotFound] when the operation fails with [expectedRefusal]; anything else is a leak. */
    private fun outcomeOf(expectedRefusal: Class<out Throwable>, leak: String, attempt: () -> Any?): IsolationOutcome =
        try {
            attempt()
            IsolationOutcome.Leaked(leak)
        } catch (failure: RuntimeException) {
            if (expectedRefusal.isInstance(failure)) IsolationOutcome.NotFound else IsolationOutcome.Leaked("unexpected ${failure.javaClass.simpleName}")
        }
}
