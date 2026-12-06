package com.stratai.gym.saas.programs.application

import com.stratai.gym.saas.catalog.api.ExerciseLookup
import com.stratai.gym.saas.catalog.api.ExerciseRef
import com.stratai.gym.saas.identity.api.AccessPolicy
import com.stratai.gym.saas.identity.api.AccessPrincipal
import com.stratai.gym.saas.identity.api.ActiveProgramLink
import com.stratai.gym.saas.identity.api.MemberAccess
import com.stratai.gym.saas.identity.api.MemberAccessReader
import com.stratai.gym.saas.programs.domain.Program
import com.stratai.gym.saas.programs.domain.ProgramDraft
import com.stratai.gym.saas.programs.domain.ProgramSource
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Why a program operation was refused. [message] is written for the caller and never contains request data. */
sealed class ProgramException(message: String) : RuntimeException(message) {
    /** The caller's role may not do this. */
    class NotAllowed : ProgramException("The caller's role may not do this")

    /** No such member or program for this caller; also what another gym's, and a member the caller may not see, look like. */
    class NotFound : ProgramException("Not found")

    class Invalid(message: String) : ProgramException(message)
}

/** A program with the names of its exercises and whether the member follows it. */
class ProgramView(val program: Program, val exercises: Map<UUID, ExerciseRef>, val active: Boolean)

/** Outbound port to the program tables. Every method joins the caller's transaction. */
interface ProgramRepository {
    /** The programs of [memberId] that were not deleted, oldest first. */
    fun listOfMember(memberId: UserId): List<Program>

    /** The program [id] unless it was deleted. */
    fun findById(id: UUID): Program?

    /** Like [findById] but holds the row lock until the transaction ends, so edits of one program are serialized. */
    fun findByIdForUpdate(id: UUID): Program?

    fun insert(program: Program)

    /**
     * Writes the new state of [program]: its columns, its days and exercises; whatever the program had and [program] no
     * longer has is retired, not deleted, so what logs refer to stays.
     */
    fun update(program: Program)

    /** Marks the program deleted; it stays for the history that refers to it. */
    fun archive(id: UUID)
}

/**
 * The programs of a member as the staff manages them and the member reads them (training-programs: Program structure,
 * Weekly schedule mapping, Assigning programs, Editing and deleting programs, Visibility).
 *
 * The member comes from the path and the gym from the caller's tenant. The role is decided before anything is read; a
 * member the caller may not reach (another gym, another trainer's, another member) is as if it did not exist.
 * Members read their programs and the staff writes them: the programs a member builds for themselves are not here yet.
 */
@Service
@Transactional
class ManageProgramsUseCase(
    private val programs: ProgramRepository,
    private val members: MemberAccessReader,
    private val activeLink: ActiveProgramLink,
    private val catalog: ExerciseLookup,
) {
    fun list(memberId: UserId): List<ProgramView> {
        val member = readable(memberId)
        val found = programs.listOfMember(memberId)
        val exercises = refsOf(found)
        return found.map { ProgramView(it, exercises, it.id == member.activeProgramId) }
    }

    fun get(memberId: UserId, programId: UUID): ProgramView {
        val member = readable(memberId)
        return view(owned(memberId, programs.findById(programId)), member)
    }

    fun create(memberId: UserId, draft: ProgramDraft): ProgramView {
        val (principal, member) = writable(memberId)
        val created = validating {
            Program.create(UUID.randomUUID(), member.gymId, memberId, principal.userId, ProgramSource.TRAINER, draft.validated())
        }
        requireUsable(created, existing = emptySet())
        programs.insert(created)
        return view(created, member)
    }

    fun update(memberId: UserId, programId: UUID, draft: ProgramDraft): ProgramView {
        val (_, member) = writable(memberId)
        val current = editable(memberId, programs.findByIdForUpdate(programId))
        val updated = validating { current.withContent(draft.validated()) }
        requireUsable(updated, existing = current.days.flatMap { day -> day.exercises.map { it.id } }.toSet())
        programs.update(updated)
        return view(updated, member)
    }

    /** Deleting archives the program and, when the member followed it, leaves them without an active program. */
    fun delete(memberId: UserId, programId: UUID) {
        writable(memberId)
        val current = editable(memberId, programs.findByIdForUpdate(programId))
        programs.archive(current.id)
        activeLink.clearIfActive(memberId, current.id)
    }

    private fun principal(): AccessPrincipal {
        val caller = TenantContextHolder.require()
        return AccessPrincipal(caller.userId ?: throw ProgramException.NotAllowed(), caller.gymId, caller.role)
    }

    private fun readable(memberId: UserId): MemberAccess {
        val principal = principal()
        if (principal.role !in READERS) throw ProgramException.NotAllowed()
        return members.find(memberId)?.takeIf { AccessPolicy.canReadMember(principal, it) } ?: throw ProgramException.NotFound()
    }

    private fun writable(memberId: UserId): Pair<AccessPrincipal, MemberAccess> {
        val principal = principal()
        if (principal.role !in WRITERS) throw ProgramException.NotAllowed()
        val member = members.find(memberId)?.takeIf { AccessPolicy.canManageMemberPrograms(principal, it) } ?: throw ProgramException.NotFound()
        return principal to member
    }

    /** The program must be the member's own, and the staff does not touch the ones a member made for themselves. */
    private fun editable(memberId: UserId, program: Program?): Program {
        val owned = owned(memberId, program)
        if (owned.source == ProgramSource.SELF) throw ProgramException.NotAllowed()
        return owned
    }

    private fun owned(memberId: UserId, program: Program?): Program = program?.takeIf { it.memberId == memberId } ?: throw ProgramException.NotFound()

    /**
     * Every exercise must be a global one or one of the caller's gym. One the program already has may have been retired
     * since and stays; one that is new must not be retired.
     */
    private fun requireUsable(program: Program, existing: Set<UUID>) {
        val wanted = program.days.flatMap { it.exercises }
        val refs = catalog.find(wanted.map { it.exerciseId }.toSet())
        wanted.forEach {
            val ref = refs[it.exerciseId] ?: throw ProgramException.Invalid("exerciseId ${it.exerciseId} is not an exercise of this gym or of the global catalog")
            if (ref.archived && it.id !in existing) throw ProgramException.Invalid("exerciseId ${it.exerciseId} was retired and cannot be added")
        }
    }

    private fun refsOf(found: List<Program>): Map<UUID, ExerciseRef> = catalog.find(found.flatMap { p -> p.days.flatMap { d -> d.exercises.map { it.exerciseId } } }.toSet())

    private fun view(program: Program, member: MemberAccess) = ProgramView(program, refsOf(listOf(program)), program.id == member.activeProgramId)

    private fun <T> validating(block: () -> T): T = try {
        block()
    } catch (e: IllegalArgumentException) {
        throw ProgramException.Invalid(e.message.orEmpty())
    }

    private companion object {
        val READERS = setOf(Role.MEMBER, Role.TRAINER, Role.GYM_ADMIN)
        val WRITERS = setOf(Role.TRAINER, Role.GYM_ADMIN)
    }
}
