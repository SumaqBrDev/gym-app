package com.stratai.gym.saas.architecture

import com.tngtech.archunit.base.DescribedPredicate
import com.tngtech.archunit.core.domain.JavaClass
import com.tngtech.archunit.core.domain.JavaMethodCall
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.springframework.transaction.annotation.Transactional

/** Architecture rule factories, kept separate from the production packages they are applied to. */
object WebAdapterRules {

    /**
     * Web adapters may call only use case methods that run in a transaction, either through a
     * method-level or a class-level `@Transactional`. Row level security needs a transaction on
     * every database path (design D3); a call outside one would silently see zero rows.
     * Empty matches are allowed so the rule can exist before the first adapter does.
     */
    fun callOnlyTransactionalUseCases(
        adapterPackage: String = "..adapter.in.web..",
        useCasePackage: String = "..application..",
    ): ArchRule = noClasses().that().resideInAPackage(adapterPackage)
        .should().callMethodWhere(nonTransactionalUseCaseCall(useCasePackage))
        .allowEmptyShould(true)

    private fun nonTransactionalUseCaseCall(useCasePackage: String): DescribedPredicate<JavaMethodCall> =
        DescribedPredicate.describe("a method of a class in '$useCasePackage' that is not @Transactional") { call ->
            JavaClass.Predicates.resideInAPackage(useCasePackage).test(call.targetOwner) && !isTransactional(call)
        }

    private fun isTransactional(call: JavaMethodCall): Boolean {
        val method = call.target.resolveMember().orElse(null) ?: return false
        return method.isAnnotatedWith(Transactional::class.java) || method.owner.isAnnotatedWith(Transactional::class.java)
    }
}
