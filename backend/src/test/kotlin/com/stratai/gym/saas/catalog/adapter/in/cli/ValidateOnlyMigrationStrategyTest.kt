package com.stratai.gym.saas.catalog.adapter.`in`.cli

import com.stratai.gym.saas.db.TestRoles
import com.stratai.gym.saas.shared.CommandRefusedException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.flywaydb.core.Flyway
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName

/** The import never migrates: a database behind the code is refused with a message, and nothing is applied. */
class ValidateOnlyMigrationStrategyTest {
    private fun flyway(container: PostgreSQLContainer, target: String? = null): Flyway =
        Flyway.configure()
            .dataSource(container.jdbcUrl, TestRoles.OWNER_USER, TestRoles.OWNER_PASSWORD)
            .locations("classpath:db/migration")
            .apply { if (target != null) target(target) }
            .load()

    private fun database(): PostgreSQLContainer =
        PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
            .withUsername(TestRoles.BOOTSTRAP_USER).withPassword(TestRoles.BOOTSTRAP_PASSWORD).withDatabaseName("gym")
            .apply { start(); TestRoles.provisionOwner(this); TestRoles.provisionApp(this) }

    @Test
    fun `pending migrations are refused with a clear message and none is applied`() {
        database().use { container ->
            flyway(container, target = "5").migrate()
            val full = flyway(container)
            val appliedBefore = full.info().applied().size

            val refused = assertFailsWith<CommandRefusedException> { ValidateOnlyMigrationStrategy().migrate(full) }

            assertTrue(refused.message.orEmpty().contains("pending", ignoreCase = true), refused.message)
            assertTrue(refused.message.orEmpty().contains("not migrate"), refused.message)
            assertEquals(appliedBefore, full.info().applied().size, "nothing was migrated")
            assertTrue(full.info().pending().isNotEmpty())
        }
    }

    @Test
    fun `a database that is up to date passes`() {
        database().use { container ->
            val full = flyway(container).also { it.migrate() }

            ValidateOnlyMigrationStrategy().migrate(full)

            assertTrue(full.info().pending().isEmpty())
        }
    }
}
