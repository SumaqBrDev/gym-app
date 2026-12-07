package com.stratai.gym.saas.architecture.fixtures.compliant.adapter.`in`.web

import com.stratai.gym.saas.architecture.fixtures.compliant.application.AuditPort
import com.stratai.gym.saas.architecture.fixtures.compliant.application.ClassLevelUseCase
import com.stratai.gym.saas.architecture.fixtures.compliant.application.CoordinatedPort
import com.stratai.gym.saas.architecture.fixtures.compliant.application.MarkedCoordinatorUseCase
import com.stratai.gym.saas.architecture.fixtures.compliant.application.MethodLevelCoordinatorUseCase
import com.stratai.gym.saas.architecture.fixtures.compliant.application.DefaultArgUseCase
import com.stratai.gym.saas.architecture.fixtures.compliant.application.GreetingPort
import com.stratai.gym.saas.architecture.fixtures.compliant.application.MemberSummary
import com.stratai.gym.saas.architecture.fixtures.compliant.application.MethodLevelUseCase
import com.stratai.gym.saas.architecture.fixtures.compliant.application.PropagationUseCase

class CompliantController(
    private val a: ClassLevelUseCase,
    private val b: MethodLevelUseCase,
    private val port: GreetingPort,
    private val defaults: DefaultArgUseCase,
    private val audit: AuditPort,
    private val propagation: PropagationUseCase,
    private val coordinator: MarkedCoordinatorUseCase,
    private val methodCoordinator: MethodLevelCoordinatorUseCase,
    private val coordinated: CoordinatedPort,
) {
    fun viaCoordinators(): String = coordinator.run() + methodCoordinator.run() + coordinated.coordinate("ana")

    fun viaMultiImplPort(): String = audit.audit("ana")

    fun viaAcceptedPropagations(): String = propagation.requiresNew() + propagation.nested() + propagation.supports()

    fun handle(): String = a.run() + b.run()

    fun viaPort(): String = port.greet("ana")

    fun withDefaultArgument(): String = defaults.run()

    fun readDto(summary: MemberSummary): String {
        val (name, active) = summary
        return summary.name + summary.active + summary.copy(name = "x") + name + active
    }
}
