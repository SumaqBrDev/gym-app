package com.stratai.gym.saas.tenancy.adapter.`in`.web

import com.stratai.gym.saas.tenancy.application.ExpiringGym
import com.stratai.gym.saas.tenancy.application.GymMemberCount
import com.stratai.gym.saas.tenancy.application.PlatformDashboard
import com.stratai.gym.saas.tenancy.application.ViewPlatformDashboardUseCase
import java.time.LocalDate
import java.util.UUID
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/** Mirrors the `PlatformDashboard` schema of the OpenAPI contract. */
data class PlatformDashboardResponse(
    val gyms: GymCountsResponse,
    val users: UserCountsResponse,
    val membersByGym: List<GymMemberCountResponse>,
    val expiringSoon: List<ExpiringGymResponse>,
)

data class GymCountsResponse(val total: Int, val active: Int, val inactive: Int, val expired: Int, val expiringSoon: Int)

data class UserCountsResponse(val gymAdmins: Int, val trainers: Int, val members: Int)

data class GymMemberCountResponse(val gymId: UUID, val code: String, val name: String, val members: Int)

data class ExpiringGymResponse(
    val gymId: UUID,
    val code: String,
    val name: String,
    val logoMediaId: UUID?,
    val validUntil: LocalDate,
    val daysLeft: Int,
    val adminUsernames: List<String>,
)

/**
 * The SUPERADMIN's dashboard. The security chain refuses every other caller of the platform paths and the use case
 * decides on the role again.
 */
@RestController
class PlatformDashboardController(private val dashboard: ViewPlatformDashboardUseCase) {

    @GetMapping("/platform/dashboard")
    fun get() = dashboard.view().toResponse()

    private fun PlatformDashboard.toResponse() = PlatformDashboardResponse(
        GymCountsResponse(gyms.total, gyms.active, gyms.inactive, gyms.expired, gyms.expiringSoon),
        UserCountsResponse(users.gymAdmins, users.trainers, users.members),
        membersByGym.map { it.toResponse() },
        expiringSoon.map { it.toResponse() },
    )

    private fun GymMemberCount.toResponse() = GymMemberCountResponse(gymId.value, code, name, members)

    private fun ExpiringGym.toResponse() = ExpiringGymResponse(gymId.value, code, name, logoMediaId, validUntil, daysLeft, adminUsernames)
}
