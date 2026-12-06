package com.stratai.gym.saas.architecture.fixtures.compliant.adapter.`in`.web

import com.stratai.gym.saas.architecture.fixtures.compliant.application.ClassLevelUseCase
import com.stratai.gym.saas.architecture.fixtures.compliant.application.MethodLevelUseCase

class CompliantController(private val a: ClassLevelUseCase, private val b: MethodLevelUseCase) {
    fun handle(): String = a.run() + b.run()
}
