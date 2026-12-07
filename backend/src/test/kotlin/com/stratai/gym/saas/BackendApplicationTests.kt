package com.stratai.gym.saas

import java.time.Clock
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate

@Import(TestcontainersConfiguration::class)
@SpringBootTest
class BackendApplicationTests @Autowired constructor(
    private val clock: Clock,
    private val jdbc: JdbcTemplate,
) {

    @Test
    fun `context loads against a real Postgres and exposes the shared clock`() {
        assertNotNull(clock)
    }

    @Test
    fun `application datasource connects as the restricted gym_app role`() {
        assertEquals("gym_app", jdbc.queryForObject("select current_user", String::class.java))
        assertEquals(
            false,
            jdbc.queryForObject("select rolsuper from pg_roles where rolname = current_user", Boolean::class.java),
        )
    }

    @Test
    fun `flyway migrated the schema as the non-superuser gym_owner`() {
        assertEquals(
            "gym_owner",
            jdbc.queryForObject("select tableowner from pg_tables where tablename = 'gym'", String::class.java),
        )
        assertEquals(
            "gym_owner",
            jdbc.queryForObject(
                "select tableowner from pg_tables where tablename = 'flyway_schema_history'",
                String::class.java,
            ),
        )
    }
}
