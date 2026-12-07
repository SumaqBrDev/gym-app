package com.stratai.gym.saas.architecture.fixtures.violating.application

import com.stratai.gym.saas.shared.CoordinatorUseCase
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** Stand-in for a project use case marker; the rule recognises it by simple name. */
annotation class UseCase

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

/** A port with two implementations: one transactional, one not. The adapter cannot know which runs. */
interface SplitPort {
    fun split(name: String): String
}

@Service
class TransactionalSplitService : SplitPort {
    @Transactional
    override fun split(name: String): String = "tx $name"
}

@Service
class PlainSplitService : SplitPort {
    override fun split(name: String): String = "plain $name"
}

/** MANDATORY never opens a transaction, so it does not give the caller one. */
@Service
class MandatoryUseCase {
    @Transactional(propagation = Propagation.MANDATORY)
    fun mandatory(): String = "mandatory"

    @Transactional(propagation = Propagation.NEVER)
    fun never(): String = "never"

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun notSupported(): String = "notSupported"
}

/** The coordinator marker excuses only `NOT_SUPPORTED`; any other propagation that opens no transaction still fails. */
@Service
@CoordinatorUseCase
@Transactional(propagation = Propagation.MANDATORY)
class MarkedMandatoryUseCase {
    fun run(): String = "marked but mandatory"
}

/** A marker is not a transaction: without `NOT_SUPPORTED` stated explicitly the use case is just unprotected. */
@Service
@CoordinatorUseCase
class MarkedWithoutTransactionUseCase {
    fun run(): String = "marked but unannotated"
}

/** `NOT_SUPPORTED` without the marker is an undeclared opt-out. */
@Service
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class UnmarkedCoordinatorUseCase {
    fun run(): String = "unmarked"
}

/** Marked as a use case port but no implementation exists in the analysed classes. */
@UseCase
interface OrphanPort {
    fun orphan(): String
}
