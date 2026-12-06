package com.stratai.gym.saas.architecture.fixtures.compliant.adapter.`in`.web

import com.stratai.gym.saas.architecture.fixtures.compliant.application.ClassLevelUseCase
import com.stratai.gym.saas.architecture.fixtures.compliant.application.DefaultArgUseCase
import com.stratai.gym.saas.architecture.fixtures.compliant.application.GreetingPort
import com.stratai.gym.saas.architecture.fixtures.compliant.application.MemberSummary
import com.stratai.gym.saas.architecture.fixtures.compliant.application.MethodLevelUseCase

class CompliantController(
    private val a: ClassLevelUseCase,
    private val b: MethodLevelUseCase,
    private val port: GreetingPort,
    private val defaults: DefaultArgUseCase,
) {
    fun handle(): String = a.run() + b.run()

    fun viaPort(): String = port.greet("ana")

    fun withDefaultArgument(): String = defaults.run()

    fun readDto(summary: MemberSummary): String {
        val (name, active) = summary
        return summary.name + summary.active + summary.copy(name = "x") + name + active
    }
}
