package com.stratai.gym.saas.catalog.adapter.`in`.cli

import com.stratai.gym.saas.shared.CommandRefusedException
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.flywaydb.core.Flyway

/** An unreachable database is a connection problem, not a migration one, and its message never carries the URL. */
class ValidateOnlyMigrationStrategyConnectionTest {
    @Test
    fun `a database that cannot be reached is reported as a connection failure without the credentials`() {
        val flyway = Flyway.configure()
            .dataSource("jdbc:postgresql://gym_owner:s3cret@no-such-host.invalid:5432/gym", "gym_owner", "s3cret")
            .locations("classpath:db/migration")
            .connectRetries(0)
            .load()

        val refused = assertFailsWith<CommandRefusedException> { ValidateOnlyMigrationStrategy().migrate(flyway) }

        val message = refused.message.orEmpty()
        assertTrue("Could not connect to the database" in message, message)
        assertTrue("DB_URL" in message && "DB_OWNER_USER" in message && "DB_OWNER_PASSWORD" in message, message)
        assertFalse("pending" in message || "mismatched" in message, message)
        assertFalse("s3cret" in message, message)
    }
}
