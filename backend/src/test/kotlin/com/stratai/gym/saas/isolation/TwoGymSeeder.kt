package com.stratai.gym.saas.isolation

import com.stratai.gym.saas.catalog.application.BrowseExercisesUseCase
import com.stratai.gym.saas.catalog.application.ManageCustomExercisesUseCase
import com.stratai.gym.saas.catalog.application.ManageGlobalExercisesUseCase
import com.stratai.gym.saas.identity.application.ListGymAdminsUseCase
import com.stratai.gym.saas.identity.application.ManageMembersUseCase
import com.stratai.gym.saas.identity.application.ManageUsersUseCase
import com.stratai.gym.saas.identity.application.ApproveRegistrationUseCase
import com.stratai.gym.saas.identity.application.UserLifecycleUseCase
import com.stratai.gym.saas.identity.application.ProvisionUserUseCase
import com.stratai.gym.saas.identity.application.ResetPasswordUseCase
import com.stratai.gym.saas.media.application.CompleteMediaUploadUseCase
import com.stratai.gym.saas.media.application.RequestMediaUploadUseCase
import com.stratai.gym.saas.programs.application.ChooseActiveProgramUseCase
import com.stratai.gym.saas.programs.application.ManageProgramsUseCase
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import com.stratai.gym.saas.shared.probe.TenantProbe
import com.stratai.gym.saas.shared.probe.TenantProbeRepository
import com.stratai.gym.saas.tenancy.application.ManageGymsUseCase
import com.stratai.gym.saas.tenancy.application.GetOwnGymUseCase
import com.stratai.gym.saas.tenancy.application.UpdateOwnGymUseCase
import com.stratai.gym.saas.tenancy.application.ViewPlatformDashboardUseCase
import com.stratai.gym.saas.body.application.AddPhotoUseCase
import com.stratai.gym.saas.body.application.DeletePhotoUseCase
import com.stratai.gym.saas.body.application.ListPhotosUseCase
import com.stratai.gym.saas.body.application.UpdateBodyUseCase
import com.stratai.gym.saas.body.application.ViewBodyUseCase
import com.stratai.gym.saas.training.application.ListTrainerMembersUseCase
import com.stratai.gym.saas.training.application.LogWorkoutUseCase
import com.stratai.gym.saas.training.application.ViewProgressUseCase
import com.stratai.gym.saas.training.application.ViewTodayWorkoutUseCase
import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate

/**
 * Two gyms, a member of each as a [TenantContext], one probe row owned by each gym, and an active member of
 * gym B ([userB], named [usernameB]) that gym A's principal must not be able to reach.
 */
class SeededGyms(
    val a: TenantContext,
    val b: TenantContext,
    val probeA: UUID,
    val probeB: UUID,
    val userB: UserId,
    val usernameB: String,
    val mediaB: UUID,
    val exerciseB: UUID,
    val programB: UUID,
    val trainerB: UserId,
    val photoB: UUID,
    val probes: TwoGymSeeder,
) {
    /** Gym A's context as an admin who really exists nowhere: only the role and gym matter to the use cases. */
    val adminA = TenantContext(a.gymId, UserId(UUID.randomUUID()), Role.GYM_ADMIN)
}

/** The identity use cases the isolation cases drive directly, as the web adapter would. */
class IdentityOperations(
    val provision: ProvisionUserUseCase,
    val resetPassword: ResetPasswordUseCase,
    val listGymAdmins: ListGymAdminsUseCase,
    val manageUsers: ManageUsersUseCase,
    val lifecycle: UserLifecycleUseCase,
    val members: ManageMembersUseCase,
    val registrations: ApproveRegistrationUseCase,
)

/** The media use cases the isolation cases drive directly, as the web adapter would. */
class MediaOperations(val request: RequestMediaUploadUseCase, val complete: CompleteMediaUploadUseCase)

/** The catalog use cases the isolation cases drive directly, as the web adapter would. */
class CatalogOperations(val browse: BrowseExercisesUseCase, val custom: ManageCustomExercisesUseCase, val global: ManageGlobalExercisesUseCase)

/** The program use cases the isolation cases drive directly, as the web adapter would. */
class ProgramOperations(val manage: ManageProgramsUseCase, val active: ChooseActiveProgramUseCase)

/** The workout use cases the isolation cases drive directly, as the web adapter would. */
class TrainingOperations(val log: LogWorkoutUseCase, val today: ViewTodayWorkoutUseCase, val progress: ViewProgressUseCase, val trainerMembers: ListTrainerMembersUseCase)

/** The body use cases the isolation cases drive directly, as the web adapter would. */
class BodyOperations(
    val view: ViewBodyUseCase,
    val update: UpdateBodyUseCase,
    val listPhotos: ListPhotosUseCase,
    val addPhoto: AddPhotoUseCase,
    val deletePhoto: DeletePhotoUseCase,
)

/** Seeds gyms through the same transactional path production uses and offers tenant-scoped probe access. */
class TwoGymSeeder(
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val probes: TenantProbeRepository,
    val identity: IdentityOperations,
    val gyms: ManageGymsUseCase,
    val dashboard: ViewPlatformDashboardUseCase,
    val ownGym: UpdateOwnGymUseCase,
    val readOwnGym: GetOwnGymUseCase,
    val media: MediaOperations,
    val catalog: CatalogOperations,
    val programs: ProgramOperations,
    val training: TrainingOperations,
    val body: BodyOperations,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    /** The stored name of [gym], read as SYSTEM so the check itself is not subject to the tenant under test. */
    /** The stored logo of [gym], read as SYSTEM. */
    fun gymLogo(gym: GymId): UUID? = TenantContextHolder.with(system) {
        tx.execute { jdbc.queryForObject("select logo_media_id from gym where id = ?", UUID::class.java, gym.value) }
    }

    fun gymName(gym: GymId): String? = TenantContextHolder.with(system) {
        tx.execute { jdbc.queryForObject("select name from gym where id = ?", String::class.java, gym.value) }
    }

    /** Inserts a gym with a unique code (SYSTEM is the only role allowed to create tenants). */
    fun seedGym(): GymId {
        val code = "t" + UUID.randomUUID().toString().replace("-", "").take(10)
        val id = TenantContextHolder.with(system) {
            tx.execute {
                jdbc.queryForObject(
                    "insert into gym (code, name, language, timezone, valid_until) " +
                        "values (?, ?, 'en', 'UTC', current_date + 30) returning id",
                    UUID::class.java,
                    code,
                    code,
                )
            }
        }
        return GymId(checkNotNull(id))
    }

    fun member(gym: GymId) = TenantContext(gym, UserId(UUID.randomUUID()), Role.MEMBER)

    /** Inserts an active member with a Clerk id of its own, returning its id and username. */
    private fun seedMember(gym: GymId): Pair<UserId, String> {
        val username = "u" + UUID.randomUUID().toString().replace("-", "").take(8)
        val id = TenantContextHolder.with(system) {
            tx.execute {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) " +
                        "values (?, ?, ?, 'Bea', 'MEMBER', 'ACTIVE') returning id",
                    UUID::class.java,
                    gym.value,
                    "user_$username",
                    username,
                )
            }
        }
        return UserId(checkNotNull(id)) to username
    }

    /** A completed logo of [gym], inserted as SYSTEM: gym A must neither complete it nor link it as its own logo. */
    /** A progress photo of [member] in [gym], with its own PROGRESS_PHOTO media, inserted as SYSTEM. */
    private fun seedPhoto(gym: GymId, member: UserId): UUID = checkNotNull(
        TenantContextHolder.with(system) {
            tx.execute {
                val media = jdbc.queryForObject(
                    "insert into media_object (gym_id, storage_key, purpose, content_type, size_bytes, status, owner_user_id) " +
                        "values (?, ?, 'PROGRESS_PHOTO', 'image/jpeg', 1000, 'READY', ?) returning id",
                    UUID::class.java, gym.value, "gym/${gym.value}/progress_photo/${UUID.randomUUID()}", member.value,
                )
                jdbc.queryForObject("insert into progress_photo (gym_id, member_id, media_id) values (?, ?, ?) returning id", UUID::class.java, gym.value, member.value, media)
            }
        },
    )

    private fun seedMedia(gym: GymId, owner: UserId): UUID {
        val id = TenantContextHolder.with(system) {
            tx.execute {
                jdbc.queryForObject(
                    "insert into media_object (gym_id, storage_key, purpose, content_type, size_bytes, status, owner_user_id) " +
                        "values (?, ?, 'GYM_LOGO', 'image/png', 1000, 'READY', ?) returning id",
                    UUID::class.java,
                    gym.value,
                    "gym/${gym.value}/gym_logo/${UUID.randomUUID()}",
                    owner.value,
                )
            }
        }
        return checkNotNull(id)
    }

    /** A custom exercise of [gym], inserted as SYSTEM: gym A must neither read nor change it. */
    private fun seedExercise(gym: GymId): UUID {
        val id = UUID.randomUUID()
        TenantContextHolder.with(system) {
            tx.executeWithoutResult {
                jdbc.update("insert into exercise (id, gym_id, muscle_group, equipment) values (?, ?, 'chest', 'other')", id, gym.value)
                jdbc.update("insert into exercise_translation (exercise_id, locale, name) values (?, 'en', 'Isolation exercise of B')", id)
            }
        }
        return id
    }

    /** A program of [member] in [gym], inserted as SYSTEM: gym A must neither read, change nor delete it. */
    private fun seedProgram(gym: GymId, member: UserId): UUID {
        val id = UUID.randomUUID()
        TenantContextHolder.with(system) {
            tx.executeWithoutResult {
                jdbc.update("insert into member_profile (user_id, gym_id, membership_valid_until) values (?, ?, current_date + 30)", member.value, gym.value)
                jdbc.update("insert into program (id, gym_id, member_id, source, name, days_per_week) values (?, ?, ?, 'TRAINER', 'Program of B', 1)", id, gym.value, member.value)
            }
        }
        return id
    }

    fun seed(): SeededGyms {
        val a = member(seedGym())
        val gymB = seedGym()
        val b = member(gymB)
        val probeA = TenantProbe(label = "gym-a")
        val probeB = TenantProbe(label = "gym-b")
        TenantContextHolder.with(a) { tx.execute { probes.save(probeA) } }
        TenantContextHolder.with(b) { tx.execute { probes.save(probeB) } }
        val (userB, usernameB) = seedMember(gymB)
        val programB = seedProgram(gymB, userB)
        return SeededGyms(a, b, probeA.id, probeB.id, userB, usernameB, seedMedia(gymB, userB), seedExercise(gymB), programB, seedTrainer(gymB, userB), seedPhoto(gymB, userB), this)
    }

    /** An active trainer of [gym] that [member] is assigned to, inserted as SYSTEM: gym A must not list its members. */
    private fun seedTrainer(gym: GymId, member: UserId): UserId {
        val username = "t" + UUID.randomUUID().toString().replace("-", "").take(8)
        val id = TenantContextHolder.with(system) {
            tx.execute {
                val trainer = jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, 'Tess', 'TRAINER', 'ACTIVE') returning id",
                    UUID::class.java, gym.value, "user_$username", username,
                )
                jdbc.update("update member_profile set trainer_id = ? where user_id = ?", trainer, member.value)
                trainer
            }
        }
        return UserId(checkNotNull(id))
    }

    /** Reads under the bound context: [IsolationOutcome.NotFound] when invisible, otherwise a leak. */
    fun lookup(id: UUID): IsolationOutcome =
        if (find(id) == null) IsolationOutcome.NotFound else IsolationOutcome.Leaked("probe $id was readable")

    fun find(id: UUID): TenantProbe? = tx.execute { probes.findById(id).orElse(null) }

    fun delete(id: UUID) {
        tx.executeWithoutResult { probes.deleteById(id) }
    }
}
