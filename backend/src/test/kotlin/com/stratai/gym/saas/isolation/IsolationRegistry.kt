package com.stratai.gym.saas.isolation

import com.stratai.gym.saas.body.application.BodyChange
import com.stratai.gym.saas.body.application.BodyException
import com.stratai.gym.saas.catalog.application.CustomExerciseCommand
import com.stratai.gym.saas.catalog.application.ExerciseException
import com.stratai.gym.saas.catalog.application.ExerciseFilter
import com.stratai.gym.saas.catalog.application.GlobalExerciseCommand
import com.stratai.gym.saas.identity.application.ManageUserException
import com.stratai.gym.saas.identity.application.PasswordException
import com.stratai.gym.saas.identity.application.PasswordSource
import com.stratai.gym.saas.identity.application.ProvisionResult
import com.stratai.gym.saas.identity.application.ProvisionUserCommand
import com.stratai.gym.saas.identity.application.ProvisioningException
import com.stratai.gym.saas.identity.domain.UserOrigin
import com.stratai.gym.saas.media.api.MediaPurpose
import com.stratai.gym.saas.media.application.MediaException
import com.stratai.gym.saas.programs.application.ProgramException
import com.stratai.gym.saas.programs.domain.ProgramDraft
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.tenancy.application.CreateGymCommand
import com.stratai.gym.saas.tenancy.application.GymException
import com.stratai.gym.saas.tenancy.application.ManageGymsUseCase
import com.stratai.gym.saas.tenancy.application.UpdateGymCommand
import com.stratai.gym.saas.tenancy.application.UpdateOwnGymCommand
import com.stratai.gym.saas.training.application.TrainingException
import com.stratai.gym.saas.training.domain.PeriodKind
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/**
 * One entry per OpenAPI operationId. Every PR that adds an operation must add its case here;
 * the coverage test fails otherwise.
 */
object IsolationRegistry {

    val cases: Map<String, IsolationCase> = mapOf(
        "getMe" to IsolationCase.Exempt("resolves the caller from the verified JWT subject and returns only that user's own profile; it takes no client-supplied id"),
        "changeMyPassword" to IsolationCase.Exempt("changes the password of the caller resolved from the verified JWT subject; it takes no client-supplied id"),
        // The gym of a new user is the caller's tenant, never client input: the only way to aim at another gym is the command itself.
        "createUser" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ProvisioningException.GymMismatch::class.java, leak = "created a user in another gym") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.identity.provision.provision(command(gyms.b.gymId!!, "someone")) }
            }
        },
        // Public and caller-less: the request is bound to the gym its code names (as SYSTEM), so the saga must refuse a
        // command for any other gym before it writes anything.
        "registerMember" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ProvisioningException.GymMismatch::class.java, leak = "registered a member in gym B while bound to gym A") {
                TenantContextHolder.with(TenantContext(gyms.a.gymId, null, Role.SYSTEM)) {
                    gyms.probes.identity.provision.register(
                        command(gyms.b.gymId!!, "someone").copy(
                            role = Role.MEMBER,
                            origin = UserOrigin.SELF,
                            passwordSource = PasswordSource.Supplied("a-long-enough-passphrase"),
                        ),
                    )
                }
            }
        },
        "resetUserPassword" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = PasswordException.UserNotFound::class.java, leak = "reset the password of gym B's user") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.identity.resetPassword.resetPassword(gyms.userB) }
            }
        },
        // Gym A's admin addresses gym B's user by id: it must be as if the id did not exist (404, never 403) and nothing changes.
        "getUser" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ManageUserException.NotFound::class.java, leak = "read gym B's user") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.identity.manageUsers.get(gyms.userB) }
            }
        },
        "updateUser" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ManageUserException.NotFound::class.java, leak = "renamed gym B's user") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.identity.manageUsers.rename(gyms.userB, "Leak") }
            }
        },
        "deactivateUser" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ManageUserException.NotFound::class.java, leak = "deactivated gym B's user") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.identity.lifecycle.deactivate(gyms.userB) }
            }
        },
        // Same as deactivation: gym B's pending request addressed by gym A's admin is not found and stays pending.
        "approveRegistration" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ManageUserException.NotFound::class.java, leak = "approved gym B's registration") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.identity.registrations.approve(gyms.userB, LocalDate.now().plusDays(30)) }
            }
        },
        "rejectRegistration" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ManageUserException.NotFound::class.java, leak = "rejected gym B's registration") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.identity.registrations.reject(gyms.userB) }
            }
        },
        "deleteUser" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ManageUserException.NotFound::class.java, leak = "deleted gym B's user") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.identity.lifecycle.delete(gyms.userB) }
            }
        },
        // Gym A's admin aims the assignment and the membership date at gym B's member: 404, as if the id did not exist.
        "assignMemberTrainer" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ManageUserException.NotFound::class.java, leak = "assigned a trainer to gym B's member") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.identity.members.assignTrainer(gyms.userB, null) }
            }
        },
        "setMemberMembership" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ManageUserException.NotFound::class.java, leak = "set the membership of gym B's member") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.identity.members.setMembership(gyms.userB, LocalDate.now().plusYears(1)) }
            }
        },
        // A list has no id to aim at: gym A's admin must see exactly gym A's users, and gym B's member must not be among them.
        "listUsers" to IsolationCase.Covered { gyms ->
            val page = TenantContextHolder.with(gyms.adminA) { gyms.probes.identity.manageUsers.list(null, null, null, 100, 0) }
            if (page.items.any { it.user.id == gyms.userB || it.user.gymId != gyms.a.gymId }) IsolationOutcome.Leaked("listed gym B's users")
            else IsolationOutcome.NotFound
        },
        // Platform operations span tenants by design and belong to the SUPERADMIN alone: a gym's own admin, whatever
        // gym id it supplies, is refused before anything is looked up.
        // The operation takes no gym id: it edits the gym of the caller's tenant. Gym B is reachable only if that binding
        // is ever bypassed, so gym A's admin edits and gym B must be exactly as it was (and a non-admin is refused).
        // The read takes no gym id either: gym A's admin gets gym A (flag included) and never gym B; a member is refused.
        "getMyGym" to IsolationCase.Covered { gyms ->
            val seen = TenantContextHolder.with(gyms.adminA) { gyms.probes.readOwnGym.get() }
            val asMember = runCatching { TenantContextHolder.with(gyms.a) { gyms.probes.readOwnGym.get() } }
            when {
                seen.id != gyms.a.gymId -> IsolationOutcome.Leaked("gym A's admin read another gym")
                asMember.exceptionOrNull() !is GymException.NotAllowed -> IsolationOutcome.Leaked("a member read the gym settings")
                else -> IsolationOutcome.NotFound
            }
        },
        "updateMyGym" to IsolationCase.Covered { gyms ->
            val gymA = checkNotNull(gyms.a.gymId)
            val gymB = checkNotNull(gyms.b.gymId)
            val before = gyms.probes.gymName(gymB)
            TenantContextHolder.with(gyms.adminA) { gyms.probes.ownGym.update(UpdateOwnGymCommand(name = "Edited by A")) }
            val asMember = runCatching { TenantContextHolder.with(gyms.a) { gyms.probes.ownGym.update(UpdateOwnGymCommand(name = "Edited by a member")) } }
            val flagAsMember = runCatching { TenantContextHolder.with(gyms.a) { gyms.probes.ownGym.update(UpdateOwnGymCommand(memberSelfRegistration = true)) } }
            // Gym B's completed logo is invisible to gym A, so it cannot become gym A's logo either.
            val linkB = runCatching { TenantContextHolder.with(gyms.adminA) { gyms.probes.ownGym.update(UpdateOwnGymCommand(logoMediaId = gyms.mediaB)) } }
            when {
                gyms.probes.gymName(gymB) != before -> IsolationOutcome.Leaked("gym A's admin changed gym B")
                gyms.probes.gymName(gymA) != "Edited by A" -> IsolationOutcome.Leaked("the edit did not land on the caller's own gym")
                asMember.exceptionOrNull() !is GymException.NotAllowed || flagAsMember.exceptionOrNull() !is GymException.NotAllowed -> IsolationOutcome.Leaked("a member edited the gym")
                linkB.exceptionOrNull() !is GymException.Invalid || gyms.probes.gymLogo(gymA) != null -> IsolationOutcome.Leaked("gym A linked gym B's logo")
                else -> IsolationOutcome.NotFound
            }
        },
        // The gym of a new upload is the caller's tenant, never client input, and the owner role is checked first: gym A's admin
        // gets an object of gym A, and a member of gym A may not upload a logo at all.
        "createMediaUpload" to IsolationCase.Covered { gyms ->
            val created = TenantContextHolder.with(gyms.adminA) { gyms.probes.media.request.request(MediaPurpose.GYM_LOGO, "image/png", 1000) }
            val asMember = runCatching { TenantContextHolder.with(gyms.a) { gyms.probes.media.request.request(MediaPurpose.GYM_LOGO, "image/png", 1000) } }
            when {
                created.media.gymId != gyms.a.gymId -> IsolationOutcome.Leaked("the upload landed in another gym")
                asMember.exceptionOrNull() !is MediaException.NotAllowed -> IsolationOutcome.Leaked("a member uploaded a gym logo")
                else -> IsolationOutcome.NotFound
            }
        },
        // Gym A's admin addresses gym B's pending upload by id: it must be as if the id did not exist (404, never 403).
        "completeMediaUpload" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = MediaException.NotFound::class.java, leak = "completed gym B's upload") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.media.complete.complete(gyms.mediaB) }
            }
        },
        // A list has no id to aim at: gym A's admin must see exactly the global catalog and gym A's exercises, never gym B's.
        "listExercises" to IsolationCase.Covered { gyms ->
            val page = TenantContextHolder.with(gyms.adminA) { gyms.probes.catalog.browse.search(ExerciseFilter(), 100, 0) }
            if (page.items.any { it.exercise.id == gyms.exerciseB || (it.exercise.gymId != null && it.exercise.gymId != gyms.a.gymId) }) IsolationOutcome.Leaked("listed gym B's exercises")
            else IsolationOutcome.NotFound
        },
        "getExercise" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ExerciseException.NotFound::class.java, leak = "read gym B's exercise") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.catalog.browse.get(gyms.exerciseB) }
            }
        },
        // The gym of a new exercise is the caller's tenant, never input, and the role is checked first.
        "createExercise" to IsolationCase.Covered { gyms ->
            val command = CustomExerciseCommand("Own", null, "chest", "other")
            val created = TenantContextHolder.with(gyms.adminA) { gyms.probes.catalog.custom.create(command) }
            val asMember = runCatching { TenantContextHolder.with(gyms.a) { gyms.probes.catalog.custom.create(command) } }
            when {
                created.exercise.gymId != gyms.a.gymId -> IsolationOutcome.Leaked("the exercise landed in another gym")
                asMember.exceptionOrNull() !is ExerciseException.NotAllowed -> IsolationOutcome.Leaked("a member created an exercise")
                else -> IsolationOutcome.NotFound
            }
        },
        "updateExercise" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ExerciseException.NotFound::class.java, leak = "edited gym B's exercise") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.catalog.custom.update(gyms.exerciseB, CustomExerciseCommand(name = "Leak")) }
            }
        },
        // The gallery of gym B's exercise is as unreachable as the exercise: 404, and nothing is written.
        "replaceExerciseImages" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ExerciseException.NotFound::class.java, leak = "replaced the gallery of gym B's exercise") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.catalog.custom.replaceImages(gyms.exerciseB, emptyList()) }
            }
        },
        "deleteExercise" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ExerciseException.NotFound::class.java, leak = "deleted gym B's exercise") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.catalog.custom.delete(gyms.exerciseB) }
            }
        },
        // Gym A's admin addresses gym B's member and program by id: as if they did not exist, and nothing is created or changed.
        "listMemberPrograms" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ProgramException.NotFound::class.java, leak = "listed gym B's member's programs") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.programs.manage.list(gyms.userB) }
            }
        },
        "createMemberProgram" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ProgramException.NotFound::class.java, leak = "created a program for gym B's member") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.programs.manage.create(gyms.userB, ProgramDraft(null, null, null)) }
            }
        },
        "getMemberProgram" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ProgramException.NotFound::class.java, leak = "read gym B's program") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.programs.manage.get(gyms.userB, gyms.programB) }
            }
        },
        "replaceMemberProgram" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ProgramException.NotFound::class.java, leak = "replaced gym B's program") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.programs.manage.update(gyms.userB, gyms.programB, ProgramDraft(null, null, null)) }
            }
        },
        "deleteMemberProgram" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ProgramException.NotFound::class.java, leak = "deleted gym B's program") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.programs.manage.delete(gyms.userB, gyms.programB) }
            }
        },
        // A member of gym A chooses gym B's program for gym B's member: the member and the program do not exist for them.
        "setMemberActiveProgram" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ProgramException.NotFound::class.java, leak = "set gym B's member's active program") {
                TenantContextHolder.with(gyms.a) { gyms.probes.programs.active.choose(gyms.userB, gyms.programB) }
            }
        },
        // Gym A addresses gym B's member by id: the member does not exist for them, so nothing is read, logged or toggled.
        "getMemberToday" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = TrainingException.NotFound::class.java, leak = "read gym B's member's workout") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.training.today.view(gyms.userB) }
            }
        },
        "getMemberProgress" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = TrainingException.NotFound::class.java, leak = "read gym B's member's progress") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.training.progress.view(gyms.userB, PeriodKind.WEEK, null) }
            }
        },
        // A list has no id to aim at: gym B's trainer, in gym A's tenant, must see none of the members assigned to them there.
        "listTrainerMembers" to IsolationCase.Covered { gyms ->
            val asTrainerOfB = TenantContext(gyms.a.gymId, gyms.trainerB, Role.TRAINER)
            val listed = TenantContextHolder.with(asTrainerOfB) { gyms.probes.training.trainerMembers.list(true) }
            if (listed.any { it.memberId == gyms.userB }) IsolationOutcome.Leaked("listed gym B's member to a trainer of gym A")
            else IsolationOutcome.NotFound
        },
        "getMemberBody" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = BodyException.NotFound::class.java, leak = "read the body data of gym B's member") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.body.view.view(gyms.userB) }
            }
        },
        "updateMemberBody" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = BodyException.NotFound::class.java, leak = "changed the body data of gym B's member") {
                TenantContextHolder.with(gyms.a) { gyms.probes.body.update.update(gyms.userB, BodyChange(null, null, BigDecimal(80), null)) }
            }
        },
        "listMemberPhotos" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = BodyException.NotFound::class.java, leak = "listed the photos of gym B's member") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.body.listPhotos.list(gyms.userB) }
            }
        },
        // The media is gym B's own, so the refusal can only come from the member being out of reach.
        "addMemberPhoto" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = BodyException.NotFound::class.java, leak = "added a photo to gym B's member") {
                TenantContextHolder.with(gyms.a) { gyms.probes.body.addPhoto.add(gyms.userB, UUID.randomUUID(), null) }
            }
        },
        "deleteMemberPhoto" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = BodyException.NotFound::class.java, leak = "deleted a photo of gym B's member") {
                TenantContextHolder.with(gyms.a) { gyms.probes.body.deletePhoto.delete(gyms.userB, gyms.photoB) }
            }
        },
        "logMemberExercise" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = TrainingException.NotFound::class.java, leak = "logged an exercise for gym B's member") {
                TenantContextHolder.with(gyms.a) { gyms.probes.training.log.log(gyms.userB, LocalDate.now(), UUID.randomUUID()) }
            }
        },
        "unlogMemberExercise" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = TrainingException.NotFound::class.java, leak = "removed a log of gym B's member") {
                TenantContextHolder.with(gyms.a) { gyms.probes.training.log.unlog(gyms.userB, LocalDate.now(), UUID.randomUUID()) }
            }
        },
        "setMemberAttendance" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = TrainingException.NotFound::class.java, leak = "set the attendance of gym B's member") {
                TenantContextHolder.with(gyms.a) { gyms.probes.training.log.setAttendance(gyms.userB, LocalDate.now(), true) }
            }
        },
        // The global catalog belongs to the SUPERADMIN: a gym's own admin is refused by role before anything is looked up.
        "listPlatformExercises" to globalExerciseCase("listed the global catalog for management") { global, _ -> global.list(10, 0) },
        "createPlatformExercise" to globalExerciseCase("created a global exercise") { global, _ -> global.create(GlobalExerciseCommand(muscleGroup = "chest", equipment = "other")) },
        "updatePlatformExercise" to globalExerciseCase("edited an exercise through the platform path") { global, target -> global.update(target, GlobalExerciseCommand(muscleGroup = "back")) },
        "replacePlatformExerciseImages" to globalExerciseCase("replaced the gallery of an exercise through the platform path") { global, target -> global.replaceImages(target, emptyList()) },
        "retirePlatformExercise" to globalExerciseCase("retired an exercise through the platform path") { global, target -> global.retire(target) },
        // The dashboard aggregates across every gym, so a gym's own admin must be refused by role before anything is read.
        "getPlatformDashboard" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = GymException.NotAllowed::class.java, leak = "read the platform dashboard") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.dashboard.view() }
            }
        },
        "createGym" to platformCase("created a gym") { gyms, _ ->
            gyms.create(CreateGymCommand("zz" + UUID.randomUUID().toString().take(8).replace("-", ""), "Leak", "en", "UTC", LocalDate.now().plusDays(1)))
        },
        "listGyms" to platformCase("listed the gyms") { gyms, _ -> gyms.list() },
        "getGym" to platformCase("read gym B") { gyms, target -> gyms.get(target) },
        "updateGym" to platformCase("edited gym B") { gyms, target -> gyms.update(target, UpdateGymCommand(name = "Leak")) },
        "activateGym" to platformCase("activated gym B") { gyms, target -> gyms.activate(target) },
        "deactivateGym" to platformCase("deactivated gym B") { gyms, target -> gyms.deactivate(target) },
        // The superadmin acts on any gym, so a gym's own admin must be refused by role before the target is looked up:
        // neither the gym id nor the user id it supplies may have any effect.
        "createGymAdmin" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ProvisioningException.NotAllowed::class.java, leak = "created an admin in gym B") {
                TenantContextHolder.with(gyms.adminA) {
                    gyms.probes.identity.provision.provisionGymAdmin(gyms.b.gymId!!, "someone", "Someone", UUID.randomUUID().toString())
                }
            }
        },
        "listGymAdmins" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = ProvisioningException.NotAllowed::class.java, leak = "listed the admins of gym B") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.identity.listGymAdmins.list(gyms.b.gymId!!) }
            }
        },
        "resetGymAdminPassword" to IsolationCase.Covered { gyms ->
            outcomeOf(expectedRefusal = PasswordException.NotAllowed::class.java, leak = "reset the password of a user of gym B from the platform path") {
                TenantContextHolder.with(gyms.adminA) { gyms.probes.identity.resetPassword.resetGymAdminPassword(gyms.userB) }
            }
        },
    )

    private fun platformCase(leak: String, call: (ManageGymsUseCase, GymId) -> Any?) = IsolationCase.Covered { gyms ->
        outcomeOf(expectedRefusal = GymException.NotAllowed::class.java, leak = leak) {
            TenantContextHolder.with(gyms.adminA) { call(gyms.probes.gyms, gyms.b.gymId!!) }
        }
    }

    private fun globalExerciseCase(leak: String, call: (com.stratai.gym.saas.catalog.application.ManageGlobalExercisesUseCase, java.util.UUID) -> Any?) = IsolationCase.Covered { gyms ->
        outcomeOf(expectedRefusal = ExerciseException.NotAllowed::class.java, leak = leak) {
            TenantContextHolder.with(gyms.adminA) { call(gyms.probes.catalog.global, gyms.exerciseB) }
        }
    }

    /** Further cases of operations above that are not an operation of their own, so they stay out of the coverage check. */
    private val additionalCases: Map<String, IsolationCase.Covered> = mapOf(
        // A username of gym B must be invisible to gym A: reusing it is allowed and must not reveal a conflict.
        "createUser.usernameOfAnotherGymIsInvisible" to IsolationCase.Covered { gyms ->
            val result = TenantContextHolder.with(gyms.adminA) {
                runCatching { gyms.probes.identity.provision.provision(command(gyms.a.gymId!!, gyms.usernameB)) }
            }
            when {
                result.getOrNull() is ProvisionResult.Created -> IsolationOutcome.NotFound
                else -> IsolationOutcome.Leaked("gym A learned about gym B's username: ${result.exceptionOrNull()?.javaClass?.simpleName}")
            }
        },
    )

    /** Cases against the test-only tenant table; they keep the harness itself honest. */
    val probeCases: Map<String, IsolationCase.Covered> = mapOf(
        "probe.readOtherGymRowById" to IsolationCase.Covered { gyms ->
            TenantContextHolder.with(gyms.a) { gyms.probes.lookup(gyms.probeB) }
        },
        "probe.readOtherGymRowByIdReversed" to IsolationCase.Covered { gyms ->
            TenantContextHolder.with(gyms.b) { gyms.probes.lookup(gyms.probeA) }
        },
    )

    val allCovered: Map<String, IsolationCase.Covered> =
        cases.filterValues { it is IsolationCase.Covered }.mapValues { it.value as IsolationCase.Covered } + additionalCases + probeCases

    private fun command(gym: com.stratai.gym.saas.shared.GymId, username: String) = ProvisionUserCommand(
        gymId = gym,
        role = Role.TRAINER,
        username = username,
        displayName = "Trainer",
        membershipValidUntil = LocalDate.now().plusDays(30),
        idempotencyKey = UUID.randomUUID().toString(),
    )

    /** [IsolationOutcome.NotFound] when the operation fails with [expectedRefusal]; anything else is a leak. */
    private fun outcomeOf(expectedRefusal: Class<out Throwable>, leak: String, attempt: () -> Any?): IsolationOutcome =
        try {
            attempt()
            IsolationOutcome.Leaked(leak)
        } catch (failure: RuntimeException) {
            if (expectedRefusal.isInstance(failure)) IsolationOutcome.NotFound else IsolationOutcome.Leaked("unexpected ${failure.javaClass.simpleName}")
        }
}
