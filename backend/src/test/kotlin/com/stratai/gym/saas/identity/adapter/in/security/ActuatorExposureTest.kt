package com.stratai.gym.saas.identity.adapter.`in`.security

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.util.UUID
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/**
 * The container and the reverse proxy probe `/actuator/health` without credentials, so it must answer 200 for
 * anyone; nothing else of the actuator may be reachable, not even by a superadmin.
 */
@Import(TestcontainersConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class ActuatorExposureTest @Autowired constructor(
    private val mvc: MockMvc,
    private val clerk: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {

    @Test
    fun `health answers 200 UP to an unauthenticated caller`() {
        mvc.perform(get("/actuator/health"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("UP"))
    }

    @Test
    fun `health reports nothing but the status`() {
        mvc.perform(get("/actuator/health"))
            .andExpect(jsonPath("$.components").doesNotExist())
            .andExpect(jsonPath("$.details").doesNotExist())
    }

    @Test
    fun `liveness and readiness probes answer 200 to an unauthenticated caller`() {
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk)
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk)
    }

    @Test
    fun `a probe without an Origin header is never touched by CORS, a browser from an unlisted origin is`() {
        mvc.perform(get("/actuator/health").header(HttpHeaders.ORIGIN, "https://unlisted.example"))
            .andExpect(status().isForbidden)
        mvc.perform(get("/actuator/health")).andExpect(status().isOk)
    }

    @Test
    fun `no other actuator endpoint is exposed, not even to a superadmin`() {
        val token = superadminToken()
        for (endpoint in listOf("env", "beans", "metrics", "info", "configprops", "mappings", "heapdump", "loggers", "threaddump")) {
            mvc.perform(get("/actuator/$endpoint").header(HttpHeaders.AUTHORIZATION, "Bearer $token"))
                .andExpect(status().isNotFound)
        }
    }

    @Test
    fun `an unauthenticated caller gets nothing from the other actuator endpoints`() {
        for (endpoint in listOf("env", "beans", "metrics", "info")) {
            mvc.perform(get("/actuator/$endpoint")).andExpect(status().isUnauthorized)
        }
    }

    private fun superadminToken(): String {
        val subject = "user_actuator_" + UUID.randomUUID().toString().replace("-", "").take(8)
        TenantContextHolder.with(TenantContext(gymId = null, userId = null, role = Role.SYSTEM)) {
            tx.execute {
                jdbc.update(
                    "insert into app_user (clerk_user_id, username, display_name, role, status) values (?, ?, 'Root', 'SUPERADMIN', 'ACTIVE')",
                    subject,
                    subject.removePrefix("user_actuator_") + "root",
                )
            }
        }
        return TestJwts.token(clerk.baseUrl(), subject = subject)
    }
}
