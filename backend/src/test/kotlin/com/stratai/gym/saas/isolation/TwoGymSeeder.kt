package com.stratai.gym.saas.isolation

import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import com.stratai.gym.saas.shared.probe.TenantProbe
import com.stratai.gym.saas.shared.probe.TenantProbeRepository
import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate

/** Two gyms, a member of each as a [TenantContext], and one probe row owned by each gym. */
class SeededGyms(
    val a: TenantContext,
    val b: TenantContext,
    val probeA: UUID,
    val probeB: UUID,
    val probes: TwoGymSeeder,
)

/** Seeds gyms through the same transactional path production uses and offers tenant-scoped probe access. */
class TwoGymSeeder(
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val probes: TenantProbeRepository,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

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

    fun seed(): SeededGyms {
        val a = member(seedGym())
        val b = member(seedGym())
        val probeA = TenantProbe(label = "gym-a")
        val probeB = TenantProbe(label = "gym-b")
        TenantContextHolder.with(a) { tx.execute { probes.save(probeA) } }
        TenantContextHolder.with(b) { tx.execute { probes.save(probeB) } }
        return SeededGyms(a, b, probeA.id, probeB.id, this)
    }

    /** Reads under the bound context: [IsolationOutcome.NotFound] when invisible, otherwise a leak. */
    fun lookup(id: UUID): IsolationOutcome =
        if (find(id) == null) IsolationOutcome.NotFound else IsolationOutcome.Leaked("probe $id was readable")

    fun find(id: UUID): TenantProbe? = tx.execute { probes.findById(id).orElse(null) }

    fun delete(id: UUID) {
        tx.executeWithoutResult { probes.deleteById(id) }
    }
}
