package com.stratai.gym.saas.architecture

import com.tngtech.archunit.base.DescribedPredicate
import com.tngtech.archunit.core.domain.JavaClass
import com.tngtech.archunit.core.domain.JavaMethod
import com.tngtech.archunit.core.domain.JavaMethodCall
import com.tngtech.archunit.core.domain.JavaModifier
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/** Architecture rule factories, kept separate from the production packages they are applied to. */
object WebAdapterRules {

    private const val DEFAULT_SUFFIX = "\$default"
    private const val USE_CASE_MARKER = "UseCase"

    /**
     * Web adapters may call only use case methods that run in a transaction. Row level security
     * needs a transaction on every database path (design D3); a call outside one would silently
     * see zero rows.
     *
     * A use case is a class in the use case package annotated with `@Service`, `@Component` (or
     * any stereotype built on it) or an annotation named `UseCase`. A call through a port
     * interface is resolved to the implementations: `@Transactional` on the interface method, the
     * interface, or on any implementation (method or class) satisfies the rule. DTOs, accessors,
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
        val checked = if (method.name.endsWith(DEFAULT_SUFFIX)) forwardedTargets(method) else listOf(method)
        return checked.any { !isTransactional(it) }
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

    private fun isTransactional(method: JavaMethod): Boolean {
        if (declaresTransaction(method)) return true
        val owner = method.owner
        if (!owner.isInterface) return false
        return owner.allSubclasses.filter { !it.isInterface }.any { impl ->
            impl.isAnnotatedWith(Transactional::class.java) ||
                impl.allMethods.any { it.sameSignatureAs(method) && it.isAnnotatedWith(Transactional::class.java) }
        }
    }

    private fun declaresTransaction(method: JavaMethod): Boolean =
        method.isAnnotatedWith(Transactional::class.java) || method.owner.isAnnotatedWith(Transactional::class.java)

    private fun JavaMethod.sameSignatureAs(other: JavaMethod): Boolean =
        name == other.name && rawParameterTypes.map { it.name } == other.rawParameterTypes.map { it.name }
}
