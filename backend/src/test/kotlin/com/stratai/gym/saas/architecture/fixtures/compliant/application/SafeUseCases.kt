package com.stratai.gym.saas.architecture.fixtures.compliant.application

import org.springframework.transaction.annotation.Transactional

@Transactional
class ClassLevelUseCase {
    fun run(): String = "class"
}

class MethodLevelUseCase {
    @Transactional
    fun run(): String = "method"
}
