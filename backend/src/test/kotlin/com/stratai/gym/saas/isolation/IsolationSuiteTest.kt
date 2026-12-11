package com.stratai.gym.saas.isolation

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.body.application.AddPhotoUseCase
import com.stratai.gym.saas.body.application.DeletePhotoUseCase
import com.stratai.gym.saas.body.application.ListPhotosUseCase
import com.stratai.gym.saas.body.application.UpdateBodyUseCase
import com.stratai.gym.saas.body.application.ViewBodyUseCase
import com.stratai.gym.saas.catalog.application.BrowseExercisesUseCase
import com.stratai.gym.saas.catalog.application.ManageCustomExercisesUseCase
import com.stratai.gym.saas.catalog.application.ManageGlobalExercisesUseCase
import com.stratai.gym.saas.identity.application.ListGymAdminsUseCase
import com.stratai.gym.saas.identity.application.ManageMembersUseCase
import com.stratai.gym.saas.identity.application.ManageUsersUseCase
import com.stratai.gym.saas.identity.application.ApproveRegistrationUseCase
import com.stratai.gym.saas.identity.application.UserLifecycleUseCase
import com.stratai.gym.saas.identity.application.ProvisionUserUseCase
import com.stratai.gym.saas.identity.application.ProvisionUserUseCaseTest
import com.stratai.gym.saas.identity.application.ResetPasswordUseCase
import com.stratai.gym.saas.media.application.CompleteMediaUploadUseCase
import com.stratai.gym.saas.media.application.RequestMediaUploadUseCase
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.probe.TenantProbeRepository
import com.stratai.gym.saas.tenancy.application.ManageGymsUseCase
import com.stratai.gym.saas.tenancy.application.GetOwnGymUseCase
import com.stratai.gym.saas.tenancy.application.UpdateOwnGymUseCase
import com.stratai.gym.saas.programs.application.ChooseActiveProgramUseCase
import com.stratai.gym.saas.programs.application.ManageProgramsUseCase
import com.stratai.gym.saas.tenancy.application.ViewPlatformDashboardUseCase
import com.stratai.gym.saas.training.application.LogWorkoutUseCase
import com.stratai.gym.saas.training.application.ListTrainerMembersUseCase
import com.stratai.gym.saas.training.application.ViewProgressUseCase
import com.stratai.gym.saas.training.application.ViewTodayWorkoutUseCase
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate

/**
 * The tenant isolation suite: two seeded gyms, and for every operation of the OpenAPI contract a
 * case in which gym A's principal targets gym B's resources and must get 404 `NOT_FOUND`.
 * Adding an operation to the contract without registering a case fails the coverage test.
 */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@SpringBootTest
class IsolationSuiteTest @Autowired constructor(
    jdbc: JdbcTemplate,
    tx: TransactionTemplate,
    probes: TenantProbeRepository,
    provision: ProvisionUserUseCase,
    resetPassword: ResetPasswordUseCase,
    listGymAdmins: ListGymAdminsUseCase,
    manageUsers: ManageUsersUseCase,
    lifecycle: UserLifecycleUseCase,
    members: ManageMembersUseCase,
    registrations: ApproveRegistrationUseCase,
    gyms: ManageGymsUseCase,
    dashboard: ViewPlatformDashboardUseCase,
    ownGym: UpdateOwnGymUseCase,
    readOwnGym: GetOwnGymUseCase,
    requestUpload: RequestMediaUploadUseCase,
    completeUpload: CompleteMediaUploadUseCase,
    browseExercises: BrowseExercisesUseCase,
    customExercises: ManageCustomExercisesUseCase,
    globalExercises: ManageGlobalExercisesUseCase,
    programs: ManageProgramsUseCase,
    activeProgram: ChooseActiveProgramUseCase,
    logWorkout: LogWorkoutUseCase,
    todayWorkout: ViewTodayWorkoutUseCase,
    viewProgress: ViewProgressUseCase,
    listTrainerMembers: ListTrainerMembersUseCase,
    viewBody: ViewBodyUseCase,
    updateBody: UpdateBodyUseCase,
    listPhotos: ListPhotosUseCase,
    addPhoto: AddPhotoUseCase,
    deletePhoto: DeletePhotoUseCase,
) {
    private val seeder = TwoGymSeeder(jdbc, tx, probes, IdentityOperations(provision, resetPassword, listGymAdmins, manageUsers, lifecycle, members, registrations), gyms, dashboard, ownGym, readOwnGym, MediaOperations(requestUpload, completeUpload), CatalogOperations(browseExercises, customExercises, globalExercises), ProgramOperations(programs, activeProgram), TrainingOperations(logWorkout, todayWorkout, viewProgress, listTrainerMembers), BodyOperations(viewBody, updateBody, listPhotos, addPhoto, deletePhoto))

    @Test
    fun `every OpenAPI operation has an isolation case`() {
        val report = IsolationCoverage.check(operations(), IsolationRegistry.cases)

        assertTrue(report.complete, "missing isolation cases: ${report.missing}; stale cases: ${report.stale}")
    }

    @Test
    fun `an operation added to the contract without a case fails the coverage check`() {
        val report = IsolationCoverage.check(operations() + "brandNewOperation", IsolationRegistry.cases)

        assertEquals(setOf("brandNewOperation"), report.missing)
        assertTrue(!report.complete)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("covered")
    fun `gym A cannot reach gym B through the operation`(name: String) {
        val case = IsolationRegistry.allCovered.getValue(name)

        assertEquals(IsolationOutcome.NotFound, case.attempt(seeder.seed()))
    }

    @Test
    fun `harness detects a leak when the target belongs to the caller`() {
        val gyms = seeder.seed()

        val outcome = TenantContextHolder.with(gyms.a) { gyms.probes.lookup(gyms.probeA) }

        assertTrue(outcome is IsolationOutcome.Leaked)
    }

    @Test
    fun `a cross-tenant delete leaves the other gym's row untouched`() {
        val gyms = seeder.seed()

        TenantContextHolder.with(gyms.a) { gyms.probes.delete(gyms.probeB) }

        assertNotNull(TenantContextHolder.with(gyms.b) { gyms.probes.find(gyms.probeB) })
    }

    private fun operations() = OpenApiOperations.read(Path.of("../contracts/openapi/openapi.yaml"))

    companion object {
        @JvmStatic
        fun covered(): List<String> = IsolationRegistry.allCovered.keys.toList()
    }
}
