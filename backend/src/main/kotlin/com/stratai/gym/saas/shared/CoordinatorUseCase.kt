package com.stratai.gym.saas.shared

/**
 * Marks a use case that orchestrates calls to an external system (for example the identity provider) and
 * therefore runs OUTSIDE any transaction: it is `@Transactional(NOT_SUPPORTED)` and opens short transactions
 * itself through a `TransactionTemplate`, so no database connection is held while waiting for the external call.
 *
 * Web adapters must normally reach only transactional use cases (row level security needs a transaction on every
 * database path). The architecture rule accepts a `NOT_SUPPORTED` use case only when it carries this marker, so
 * opting out of the ambient transaction is always an explicit, reviewable decision.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class CoordinatorUseCase
