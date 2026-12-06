package com.stratai.gym.saas.architecture.fixtures.violating.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UnsafeUseCase {
    fun run(): String = "unsafe"
}

@Service
class MixedUseCase {
    @Transactional
    fun annotated(): String = "ok"

    fun unannotated(): String = "unsafe"
}

/** A port whose only implementation has no transaction anywhere. */
interface FarewellPort {
    fun farewell(name: String): String
}

@Service
class FarewellService : FarewellPort {
    override fun farewell(name: String): String = "bye $name"
}
