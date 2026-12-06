package com.stratai.gym.saas.architecture.fixtures.compliant.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
@Transactional
class ClassLevelUseCase {
    fun run(): String = "class"
}

@Service
class MethodLevelUseCase {
    @Transactional
    fun run(): String = "method"
}

/** A port: the adapter sees only this interface, the transaction lives on the implementation. */
interface GreetingPort {
    fun greet(name: String): String
}

@Service
class GreetingService : GreetingPort {
    @Transactional
    override fun greet(name: String): String = "hello $name"
}

/** The Kotlin default argument makes the caller invoke a synthetic `run$default`. */
@Service
@Transactional
class DefaultArgUseCase {
    fun run(label: String = "default"): String = label
}

/** A plain DTO in the application package: its accessors are not use case calls. */
data class MemberSummary(val name: String, val active: Boolean)
