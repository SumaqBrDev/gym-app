package com.stratai.gym.saas.architecture.fixtures.compliant.application

import com.stratai.gym.saas.shared.CoordinatorUseCase
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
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

/** A port whose implementations are all transactional, one per accepted propagation style. */
interface AuditPort {
    fun audit(name: String): String
}

@Service
class RequiredAuditService : AuditPort {
    @Transactional
    override fun audit(name: String): String = "required $name"
}

@Service
@Transactional(propagation = Propagation.REQUIRES_NEW)
class RequiresNewAuditService : AuditPort {
    override fun audit(name: String): String = "requiresNew $name"
}

/** Propagations that open or join a transaction are accepted. */
@Service
class PropagationUseCase {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun requiresNew(): String = "requiresNew"

    @Transactional(propagation = Propagation.NESTED)
    fun nested(): String = "nested"

    @Transactional(propagation = Propagation.SUPPORTS)
    fun supports(): String = "supports"
}

/** An explicitly marked coordinator: it opts out of the ambient transaction and opens its own. */
@Service
@CoordinatorUseCase
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class MarkedCoordinatorUseCase {
    fun run(): String = "coordinator"
}

/** Marker on the class, `NOT_SUPPORTED` on one method only. */
@Service
@CoordinatorUseCase
class MethodLevelCoordinatorUseCase {
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun run(): String = "coordinator"
}

/** A port whose only implementation is a marked coordinator. */
interface CoordinatedPort {
    fun coordinate(name: String): String
}

@Service
@CoordinatorUseCase
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CoordinatedService : CoordinatedPort {
    override fun coordinate(name: String): String = "coordinated $name"
}

/** A plain DTO in the application package: its accessors are not use case calls. */
data class MemberSummary(val name: String, val active: Boolean)
