package com.stratai.gym.saas.core.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** A scripted programs repository: set the results, inspect the writes. */
class FakeProgramsRepository : ProgramsRepository {
    var list: DataResult<List<Program>> = DataResult.Success(emptyList())
    var get: DataResult<Program> = DataResult.Failure(FailureReason.OTHER)
    var create: DataResult<Program> = DataResult.Failure(FailureReason.OTHER)
    var replace: DataResult<Program> = DataResult.Failure(FailureReason.OTHER)
    var delete: DataResult<Unit> = DataResult.Success(Unit)

    /** What the server answers when a program is chosen; by default the id that was sent. */
    var setActive: DataResult<String?>? = null
    var catalog: DataResult<List<CatalogExercise>> = DataResult.Success(emptyList())
    var listCalls = 0
    val created = mutableListOf<ProgramDraft>()
    val replaced = mutableListOf<Pair<String, ProgramDraft>>()
    val deleted = mutableListOf<String>()
    val activations = mutableListOf<String?>()
    val searches = mutableListOf<String>()

    /** Every call as operation to member id, to check whose data a screen asked for. */
    val calls = mutableListOf<Pair<String, String>>()

    /** The last trackMembership each write was asked with, by operation. */
    val tracking = mutableMapOf<String, Boolean>()

    /** When set, [exercises] answers with what was scripted when it was called, but only once this completes. */
    /** When set, [create] answers with what was scripted when it was called, but only once this completes. */
    var createGate: CompletableDeferred<Unit>? = null

    var searchGate: CompletableDeferred<Unit>? = null

    /** When set, [list] answers with what was scripted when it was called, but only once this completes. */
    var listGate: CompletableDeferred<Unit>? = null

    /** Makes the wait on [listGate] ignore cancellation, like a request that cannot be interrupted: only the screen can drop its answer. */
    var listIgnoresCancellation = false

    /** When set, [get] answers with what was scripted when it was called, but only once this completes. */
    var getGate: CompletableDeferred<Unit>? = null

    override suspend fun list(memberId: String): DataResult<List<Program>> {
        calls += "list" to memberId
        listCalls++
        val answer = list
        if (listIgnoresCancellation) withContext(NonCancellable) { listGate?.await() } else listGate?.await()
        return answer
    }

    override suspend fun get(memberId: String, programId: String): DataResult<Program> {
        calls += "get" to memberId
        val answer = get
        getGate?.await()
        return answer
    }

    override suspend fun create(memberId: String, draft: ProgramDraft, trackMembership: Boolean): DataResult<Program> {
        calls += "create" to memberId
        tracking["create"] = trackMembership
        created += draft
        val answer = create
        createGate?.await()
        return answer
    }

    override suspend fun replace(memberId: String, programId: String, draft: ProgramDraft, trackMembership: Boolean): DataResult<Program> {
        calls += "replace" to memberId
        tracking["replace"] = trackMembership
        replaced += programId to draft
        return replace
    }

    override suspend fun delete(memberId: String, programId: String, trackMembership: Boolean): DataResult<Unit> {
        calls += "delete" to memberId
        tracking["delete"] = trackMembership
        deleted += programId
        return delete
    }

    override suspend fun setActive(memberId: String, programId: String?): DataResult<String?> {
        activations += programId
        return setActive ?: DataResult.Success(programId)
    }

    override suspend fun exercises(memberId: String, text: String): DataResult<List<CatalogExercise>> {
        calls += "exercises" to memberId
        searches += text
        val answer = catalog
        searchGate?.await()
        return answer
    }
}
