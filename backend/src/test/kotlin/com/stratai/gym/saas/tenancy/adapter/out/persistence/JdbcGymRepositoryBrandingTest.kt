package com.stratai.gym.saas.tenancy.adapter.out.persistence

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import com.stratai.gym.saas.tenancy.application.GymRepository
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate

/** `updateBranding` writes the name, language and logo of a gym and nothing else, under a gym admin's own context. */
@Import(TestcontainersConfiguration::class)
@SpringBootTest
class JdbcGymRepositoryBrandingTest @Autowired constructor(
    private val gyms: GymRepository,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    @Test
    fun `updateBranding changes the name and language, bumps the version and leaves the protected columns alone`() {
        val gymId = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into gym (code, name, language, timezone, valid_until) values (?, 'Seed', 'en', 'America/Lima', date '2027-01-31') returning id",
                    UUID::class.java, "g" + UUID.randomUUID().toString().replace("-", "").take(8),
                )
            },
        )
        val admin = TenantContext(gymId = GymId(gymId), userId = UserId(UUID.randomUUID()), role = Role.GYM_ADMIN)

        TenantContextHolder.with(admin) { tx.execute { gyms.updateBranding(GymId(gymId), "Renamed", "pt-BR", null, true) } }

        val stored = checkNotNull(asSystem { jdbc.queryForMap("select name, language, member_self_registration, timezone, status, valid_until::text as valid_until, version from gym where id = ?", gymId) })
        assertEquals("Renamed", stored["name"])
        assertEquals("pt-BR", stored["language"])
        assertEquals(true, stored["member_self_registration"])
        assertEquals("America/Lima", stored["timezone"])
        assertEquals("ACTIVE", stored["status"])
        assertEquals("2027-01-31", stored["valid_until"])
        assertEquals(1L, (stored["version"] as Number).toLong())
    }
}
