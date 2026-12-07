package com.stratai.gym.saas.body.adapter.out.persistence

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.body.adapter.`in`.web.BodyTestSupport
import com.stratai.gym.saas.body.application.BodyChange
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.transaction.support.TransactionTemplate

/** The update names the gym itself, so it does not lean on row level security alone (the `SYSTEM` role spans gyms). */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class JdbcMemberBodyRepositoryTest @Autowired constructor(
    mvc: MockMvc,
    jwks: WireMockServer,
    jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val bodies: JdbcMemberBodyRepository,
) {
    private val support = BodyTestSupport(mvc, jwks, jdbc, tx)

    private fun updateAs(gym: GymId, member: UserId): Any? =
        TenantContextHolder.with(TenantContext(gymId = gym, userId = null, role = Role.SYSTEM)) {
            tx.execute { bodies.update(member, BodyChange(BigDecimal("170"), null, null, null)) }
        }

    @Test
    fun `an update bound to another gym finds no member, even for a role that spans gyms`() {
        val gym = support.gym()
        val other = support.gym()

        assertNull(updateAs(GymId(other.id), UserId(gym.member.id)))
        assertNotNull(updateAs(GymId(gym.id), UserId(gym.member.id)))
    }
}
