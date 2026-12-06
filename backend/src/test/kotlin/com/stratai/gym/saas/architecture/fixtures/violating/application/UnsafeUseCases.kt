package com.stratai.gym.saas.architecture.fixtures.violating.application

import org.springframework.transaction.annotation.Transactional

class UnsafeUseCase {
    fun run(): String = "unsafe"
}

class MixedUseCase {
    @Transactional
    fun annotated(): String = "ok"

    fun unannotated(): String = "unsafe"
}
