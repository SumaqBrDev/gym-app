package com.stratai.gym.saas.core.data

import com.stratai.gym.saas.core.network.api.CatalogApi
import com.stratai.gym.saas.core.network.api.model.Exercise as ApiExercise
import java.util.UUID
import javax.inject.Inject

/** One exercise of the catalog, behind an interface so view models are tested with a fake. */
interface CatalogRepository {
    /** The exercise in the gym's language, or [FailureReason.NOT_FOUND] when it was retired or is not visible to the caller. */
    suspend fun exercise(exerciseId: String): DataResult<ExerciseDetail>
}

class RetrofitCatalogRepository @Inject constructor(private val catalog: CatalogApi) : CatalogRepository {
    // A read of the catalog says nothing about any member's membership, so it never touches the expired flag.
    override suspend fun exercise(exerciseId: String) =
        call(true) { catalog.getExercise(UUID.fromString(exerciseId)) }.require { it.toDetail() }
}

private fun ApiExercise.toDetail() = ExerciseDetail(
    id = id.toString(),
    name = name,
    description = description,
    images = images.sortedBy { it.position }.map { ExerciseImage(it.position, it.mediaId.toString(), it.url.toString()) },
)
