package com.stratai.gym.saas.core.data

import com.stratai.gym.saas.core.network.api.TrainingApi
import javax.inject.Inject

/** A member assigned to the signed-in trainer. [monthly] is null when the server sent no progress for them. */
data class TrainerMember(val memberId: String, val username: String, val displayName: String, val monthly: Progress?)

/** The trainer's side of the data, behind an interface so view models are tested with a fake. */
interface TrainerRepository {
    /** The active members assigned to the trainer, ordered by the server, with this month's progress. At most 200. */
    suspend fun members(): DataResult<List<TrainerMember>>
}

class RetrofitTrainerRepository @Inject constructor(private val training: TrainingApi) : TrainerRepository {
    override suspend fun members(): DataResult<List<TrainerMember>> =
        call { training.listTrainerMembers(TrainingApi.IncludeListTrainerMembers.MONTHLY_PROGRESS) }
            .require { list -> list.items.map { TrainerMember(it.memberId.toString(), it.username, it.displayName, it.monthlyProgress?.toDomain()) } }
}
