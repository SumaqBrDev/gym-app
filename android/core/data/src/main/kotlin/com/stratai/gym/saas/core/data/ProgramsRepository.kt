package com.stratai.gym.saas.core.data

import com.stratai.gym.saas.core.network.api.CatalogApi
import com.stratai.gym.saas.core.network.api.ProgramsApi
import com.stratai.gym.saas.core.network.api.model.ActiveProgramRequest
import java.util.UUID
import javax.inject.Inject
import retrofit2.Response

/** The programs of a member and the exercise catalog, behind an interface so view models are tested with a fake. */
interface ProgramsRepository {
    suspend fun list(memberId: String): DataResult<List<Program>>

    suspend fun get(memberId: String, programId: String): DataResult<Program>

    /**
     * Creates a program. The server has no idempotency key: a retry may duplicate it. A trainer writing for a member
     * passes `trackMembership = false` (also on [replace] and [delete]): the answer says nothing about that member's
     * renewal as seen from the trainer's device, so it must not touch the expired flag.
     */
    suspend fun create(memberId: String, draft: ProgramDraft, trackMembership: Boolean = true): DataResult<Program>

    /** Replaces the whole program; the ids in [draft] keep the exercises (and their logs) the member did not touch. */
    suspend fun replace(memberId: String, programId: String, draft: ProgramDraft, trackMembership: Boolean = true): DataResult<Program>

    suspend fun delete(memberId: String, programId: String, trackMembership: Boolean = true): DataResult<Unit>

    /** Follows [programId], or none when null. Returns the program that is active afterwards. */
    suspend fun setActive(memberId: String, programId: String?): DataResult<String?>

    /** The catalog the gym can use, filtered by the [text] when it is not blank. */
    suspend fun exercises(memberId: String, text: String): DataResult<List<CatalogExercise>>
}

class RetrofitProgramsRepository @Inject constructor(
    private val programs: ProgramsApi,
    private val catalog: CatalogApi,
    private val membership: MembershipStatus,
) : ProgramsRepository {
    override suspend fun list(memberId: String) =
        membership.send(memberId, write = false) { programs.listMemberPrograms(UUID.fromString(memberId)) }
            .require { list -> list.items.map { it.toDomain() } }

    override suspend fun get(memberId: String, programId: String) =
        membership.send(memberId, write = false) { programs.getMemberProgram(UUID.fromString(memberId), UUID.fromString(programId)) }.require { it.toDomain() }

    /** A write that judges the member's membership, or a plain call when the writer is not the member. */
    private suspend fun <A> write(memberId: String, trackMembership: Boolean, request: suspend () -> Response<A>): DataResult<A?> =
        if (trackMembership) membership.send(memberId, write = true, request) else call(request)

    override suspend fun create(memberId: String, draft: ProgramDraft, trackMembership: Boolean) =
        write(memberId, trackMembership) { programs.createMemberProgram(UUID.fromString(memberId), draft.toRequest()) }.require { it.toDomain() }

    override suspend fun replace(memberId: String, programId: String, draft: ProgramDraft, trackMembership: Boolean) =
        write(memberId, trackMembership) { programs.replaceMemberProgram(UUID.fromString(memberId), UUID.fromString(programId), draft.toRequest()) }
            .require { it.toDomain() }

    override suspend fun delete(memberId: String, programId: String, trackMembership: Boolean): DataResult<Unit> =
        when (val result = write(memberId, trackMembership) { programs.deleteMemberProgram(UUID.fromString(memberId), UUID.fromString(programId)) }) {
            is DataResult.Failure -> result
            is DataResult.Success -> DataResult.Success(Unit)
        }

    override suspend fun setActive(memberId: String, programId: String?) =
        membership.send(memberId, write = true) { programs.setMemberActiveProgram(UUID.fromString(memberId), ActiveProgramRequest(programId?.let(UUID::fromString))) }
            .require { it.programId?.toString() }

    override suspend fun exercises(memberId: String, text: String) =
        membership.send(memberId, write = false) { catalog.listExercises(q = text.trim().ifEmpty { null }) }
            .require { page -> page.items.map { CatalogExercise(it.id.toString(), it.name, it.muscleGroup.value, it.equipment.value, it.thumbnail()) } }
}

/** The first step image, whatever order the gallery arrived in. */
private fun com.stratai.gym.saas.core.network.api.model.Exercise.thumbnail(): ExerciseImage? =
    images.minByOrNull { it.position }?.let { ExerciseImage(it.position, it.mediaId.toString(), it.url.toString()) }
