package com.stratai.gym.saas.core.data

import com.stratai.gym.saas.core.network.api.CatalogApi
import com.stratai.gym.saas.core.network.api.ProgramsApi
import com.stratai.gym.saas.core.network.api.model.ActiveProgramRequest
import java.util.UUID
import javax.inject.Inject

/** The programs of a member and the exercise catalog, behind an interface so view models are tested with a fake. */
interface ProgramsRepository {
    suspend fun list(memberId: String): DataResult<List<Program>>

    suspend fun get(memberId: String, programId: String): DataResult<Program>

    /** Creates a program the member makes for themselves. The server has no idempotency key: a retry may duplicate it. */
    suspend fun create(memberId: String, draft: ProgramDraft): DataResult<Program>

    /** Replaces the whole program; the ids in [draft] keep the exercises (and their logs) the member did not touch. */
    suspend fun replace(memberId: String, programId: String, draft: ProgramDraft): DataResult<Program>

    suspend fun delete(memberId: String, programId: String): DataResult<Unit>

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

    override suspend fun create(memberId: String, draft: ProgramDraft) =
        membership.send(memberId, write = true) { programs.createMemberProgram(UUID.fromString(memberId), draft.toRequest()) }.require { it.toDomain() }

    override suspend fun replace(memberId: String, programId: String, draft: ProgramDraft) =
        membership.send(memberId, write = true) { programs.replaceMemberProgram(UUID.fromString(memberId), UUID.fromString(programId), draft.toRequest()) }
            .require { it.toDomain() }

    override suspend fun delete(memberId: String, programId: String): DataResult<Unit> =
        when (val result = membership.send(memberId, write = true) { programs.deleteMemberProgram(UUID.fromString(memberId), UUID.fromString(programId)) }) {
            is DataResult.Failure -> result
            is DataResult.Success -> DataResult.Success(Unit)
        }

    override suspend fun setActive(memberId: String, programId: String?) =
        membership.send(memberId, write = true) { programs.setMemberActiveProgram(UUID.fromString(memberId), ActiveProgramRequest(programId?.let(UUID::fromString))) }
            .require { it.programId?.toString() }

    override suspend fun exercises(memberId: String, text: String) =
        membership.send(memberId, write = false) { catalog.listExercises(q = text.trim().ifEmpty { null }) }
            .require { page -> page.items.map { CatalogExercise(it.id.toString(), it.name, it.muscleGroup.value, it.equipment.value) } }
}
