package com.stratai.gym.saas.architecture

import com.tngtech.archunit.base.DescribedPredicate
import com.tngtech.archunit.core.domain.JavaClass
import com.tngtech.archunit.core.domain.JavaMethod
import com.tngtech.archunit.core.domain.JavaMethodCall
import com.tngtech.archunit.core.domain.JavaModifier
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** Architecture rule factories, kept separate from the production packages they are applied to. */
object WebAdapterRules {

    private const val DEFAULT_SUFFIX = "\$default"
    private const val USE_CASE_MARKER = "UseCase"
    private const val COORDINATOR_MARKER = "CoordinatorUseCase"

    /**
     * Web adapters may call only use case methods that run in a transaction. Row level security
     * needs a transaction on every database path (design D3); a call outside one would silently
     * see zero rows.
     *
     * A use case is a class in the use case package annotated with `@Service`, `@Component` (or
     * any stereotype built on it) or an annotation named `UseCase`. A call through a port
     * interface is resolved to the implementations: `@Transactional` on the interface method, the
     * interface, or on EVERY implementation (method or class, and at least one must exist)
     * satisfies the rule. Only propagations that open or join a transaction count (REQUIRED,
     * REQUIRES_NEW, NESTED, SUPPORTS), plus `NOT_SUPPORTED` on a class explicitly marked
     * `@CoordinatorUseCase` (a coordinator that opens its own short transactions around external calls;
     * the marker without `NOT_SUPPORTED`, or `NOT_SUPPORTED` without the marker, is still a violation).
     * DTOs, accessors,
     * `copy`/`componentN` and other non use case types are not checked, and a Kotlin `$default`
     * bridge is judged by the method it forwards to. Empty matches are allowed so the rule can
     * exist before the first adapter does.
     */
    fun callOnlyTransactionalUseCases(
        adapterPackage: String = "..adapter.in.web..",
        useCasePackage: String = "..application..",
    ): ArchRule = noClasses().that().resideInAPackage(adapterPackage)
        .should().callMethodWhere(nonTransactionalUseCaseCall(useCasePackage))
        .allowEmptyShould(true)

    private fun nonTransactionalUseCaseCall(useCasePackage: String): DescribedPredicate<JavaMethodCall> =
        DescribedPredicate.describe("a use case method in '$useCasePackage' that is not @Transactional") { call ->
            val owner = call.targetOwner
            JavaClass.Predicates.resideInAPackage(useCasePackage).test(owner) &&
                isUseCaseType(owner) &&
                violates(call)
        }

    private fun violates(call: JavaMethodCall): Boolean {
        val method = call.target.resolveMember().orElse(null) ?: return false
        if (method.modifiers.contains(JavaModifier.SYNTHETIC) && !method.name.endsWith(DEFAULT_SUFFIX)) return false
        if (!method.name.endsWith(DEFAULT_SUFFIX)) return !isTransactional(method)
        // A bridge whose real target cannot be found proves nothing, so it is reported.
        val forwarded = forwardedTargets(method)
        return forwarded.isEmpty() || forwarded.any { !isTransactional(it) }
    }

    /** The non synthetic methods a Kotlin `name$default` bridge forwards to. */
    private fun forwardedTargets(bridge: JavaMethod): List<JavaMethod> {
        val name = bridge.name.removeSuffix(DEFAULT_SUFFIX)
        return bridge.owner.methods.filter { it.name == name && !it.modifiers.contains(JavaModifier.SYNTHETIC) }
    }

    private fun isUseCaseType(type: JavaClass): Boolean =
        isUseCaseClass(type) || (type.isInterface && type.allSubclasses.any { isUseCaseClass(it) })

    private fun isUseCaseClass(type: JavaClass): Boolean =
        !type.isInterface && (type.isMetaAnnotatedWith(Component::class.java) || hasMarker(type)) ||
            type.isInterface && hasMarker(type)

    private fun hasMarker(type: JavaClass): Boolean =
        type.annotations.any { it.rawType.simpleName == USE_CASE_MARKER }

    /**
     * A method on a class is transactional when its effective `@Transactional` opens or joins a
     * transaction. A method on a port is transactional when the port declares it or when at least
     * one implementation exists and EVERY implementation is transactional: the adapter cannot
     * know which one Spring injects.
     */
    private fun isTransactional(method: JavaMethod): Boolean {
        if (declaresTransaction(method)) return true
        val owner = method.owner
        if (!owner.isInterface) return false
        val implementations = owner.allSubclasses.filter { !it.isInterface }
        return implementations.isNotEmpty() && implementations.all { impl ->
            val implMethod = impl.allMethods.firstOrNull { !it.owner.isInterface && it.sameSignatureAs(method) }
            if (implMethod != null) declaresTransaction(implMethod) else classTransaction(impl) != null
        }
    }

    private fun declaresTransaction(method: JavaMethod): Boolean {
        // A method level annotation overrides the class level one, as in Spring.
        val effective = method.tryGetAnnotationOfType(Transactional::class.java).orElse(null)
            ?: type(method.owner)
        return effective != null && accepts(effective, method.owner)
    }

    private fun classTransaction(type: JavaClass): Transactional? =
        type(type)?.takeIf { accepts(it, type) }

    private fun type(type: JavaClass): Transactional? = type.tryGetAnnotationOfType(Transactional::class.java).orElse(null)

    /**
     * Whether [transactional] on a member of [owner] gives the caller what the rule needs: a propagation that opens
     * or joins a transaction, or `NOT_SUPPORTED` on a use case explicitly marked `@CoordinatorUseCase` (it opens its
     * own short transactions and must say so).
     */
    private fun accepts(transactional: Transactional, owner: JavaClass): Boolean =
        transactional.propagation in TRANSACTION_OPENING ||
            (transactional.propagation == Propagation.NOT_SUPPORTED && owner.annotations.any { it.rawType.simpleName == COORDINATOR_MARKER })

    /** Propagations that open or join a transaction; MANDATORY, NEVER and NOT_SUPPORTED do not. */
    private val TRANSACTION_OPENING =
        setOf(Propagation.REQUIRED, Propagation.REQUIRES_NEW, Propagation.NESTED, Propagation.SUPPORTS)

    private fun JavaMethod.sameSignatureAs(other: JavaMethod): Boolean =
        name == other.name && rawParameterTypes.map { it.name } == other.rawParameterTypes.map { it.name }
}
