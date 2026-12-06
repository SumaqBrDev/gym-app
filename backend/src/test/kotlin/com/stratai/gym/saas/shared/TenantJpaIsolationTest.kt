package com.stratai.gym.saas.shared

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.shared.probe.TenantProbe
import com.stratai.gym.saas.shared.probe.TenantProbeRepository
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate

@Import(TestcontainersConfiguration::class)
@SpringBootTest
class TenantJpaIsolationTest @Autowired constructor(
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val probes: TenantProbeRepository,
) {

    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    private fun <T> asContext(context: TenantContext?, block: () -> T): T? =
        if (context == null) tx.execute { block() } else TenantContextHolder.with(context) { tx.execute { block() } }

    private fun seedGym(): GymId {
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

    private fun member(gym: GymId) = TenantContext(gym, UserId(UUID.randomUUID()), Role.MEMBER)

    private fun settings(): Triple<String?, String?, Int?> = Triple(
        jdbc.queryForObject("select nullif(current_setting('app.gym_id', true), '')", String::class.java),
        jdbc.queryForObject("select nullif(current_setting('app.role', true), '')", String::class.java),
        jdbc.queryForObject("select pg_backend_pid()", Int::class.javaObjectType),
    )

    @Test
    fun `transaction begins with app gym_id and app role bound to the tenant context`() {
        val gym = seedGym()

        val (boundGym, boundRole, _) = checkNotNull(asContext(member(gym)) { settings() })

        assertEquals(gym.value.toString(), boundGym)
        assertEquals("MEMBER", boundRole)
    }

    @Test
    fun `platform role binds the role with an empty gym_id`() {
        val (boundGym, boundRole, _) = checkNotNull(asContext(system) { settings() })

        assertNull(boundGym)
        assertEquals("SYSTEM", boundRole)
    }

    @Test
    fun `tenant settings do not leak to the next transaction on the same pooled connection`() {
        val gym = seedGym()

        val first = checkNotNull(asContext(member(gym)) { settings() })
        val second = checkNotNull(asContext(null) { settings() })

        assertEquals(first.third, second.third, "both transactions must share one physical connection")
        assertEquals(gym.value.toString(), first.first)
        assertNull(second.first)
        assertNull(second.second)
    }

    @Test
    fun `tenant settings do not leak to non-transactional statements after a commit`() {
        val gym = seedGym()

        asContext(member(gym)) { settings() }
        val outside = settings()

        assertNull(outside.first)
        assertNull(outside.second)
    }

    @Test
    fun `tenant settings are cleared when the transaction rolls back`() {
        val gym = seedGym()

        runCatching {
            TenantContextHolder.with(member(gym)) { tx.execute { settings(); error("boom") } }
        }
        val after = checkNotNull(asContext(null) { settings() })

        assertNull(after.first)
        assertNull(after.second)
    }

    @Test
    fun `tenant id discriminator stamps new rows with the context gym`() {
        val gym = seedGym()
        val probe = TenantProbe(label = "stamped")

        asContext(member(gym)) { probes.save(probe) }

        val stored = asContext(system) {
            jdbc.queryForObject("select gym_id from tenant_probe where id = ?", UUID::class.java, probe.id)
        }
        assertEquals(gym.value, stored)
    }

    @Test
    fun `find by id returns own rows and hides another gym's rows`() {
        val gymA = seedGym()
        val gymB = seedGym()
        val probe = TenantProbe(label = "a-only")
        asContext(member(gymA)) { probes.save(probe) }

        val fromA = asContext(member(gymA)) { probes.findById(probe.id).orElse(null) }
        val fromB = asContext(member(gymB)) { probes.findById(probe.id).orElse(null) }

        assertEquals("a-only", assertNotNull(fromA).label)
        assertNull(fromB)
    }

    @Test
    fun `queries without a tenant context see nothing in either layer`() {
        val gym = seedGym()
        val probe = TenantProbe(label = "hidden")
        asContext(member(gym)) { probes.save(probe) }

        val viaJpa = asContext(null) { probes.findById(probe.id).orElse(null) }
        val viaSql = asContext(null) { jdbc.queryForObject("select count(*) from tenant_probe", Long::class.java) }

        assertNull(viaJpa)
        assertEquals(0L, viaSql)
    }

    @Test
    fun `hibernate filters on its own even when row level security is bypassed`() {
        val gym = seedGym()
        val probe = TenantProbe(label = "app-layer")
        asContext(member(gym)) { probes.save(probe) }
        val superadmin = TenantContext(gymId = null, userId = null, role = Role.SUPERADMIN)

        val viaSql = asContext(superadmin) {
            jdbc.queryForObject("select count(*) from tenant_probe where id = ?", Long::class.java, probe.id)
        }
        val viaJpa = asContext(superadmin) { probes.findById(probe.id).orElse(null) }

        assertEquals(1L, viaSql, "RLS lets platform roles through")
        assertNull(viaJpa, "@TenantId must still fail closed for a context without a gym")
    }

    @Test
    fun `set_config is only issued by the tenant transaction manager`() {
        val main = TenantBindingScan.mainSources()

        assertEquals(emptyList(), TenantBindingScan.offenders(main))
        assertTrue(
            java.nio.file.Files.readString(main.resolve("kotlin/com/stratai/gym/saas/shared/TenantJpaTransactionManager.kt"))
                .contains("set_config("),
            "the exempted file must be the one that really binds the tenant",
        )
    }
}
