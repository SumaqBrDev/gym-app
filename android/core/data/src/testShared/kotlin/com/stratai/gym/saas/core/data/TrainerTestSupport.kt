package com.stratai.gym.saas.core.data

import kotlinx.coroutines.CompletableDeferred

/** A scripted trainer repository. */
class FakeTrainerRepository : TrainerRepository {
    var members: DataResult<List<TrainerMember>> = DataResult.Success(emptyList())
    var calls = 0

    /** When set, [members] answers with what was scripted when it was called, but only once this completes. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun members(): DataResult<List<TrainerMember>> {
        calls++
        val answer = members
        gate?.await()
        return answer
    }
}
