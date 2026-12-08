package com.stratai.gym.saas.catalog.adapter.`in`.cli

import com.stratai.gym.saas.shared.CommandRefusedException
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.FlywayException
import org.flywaydb.core.api.exception.FlywayValidateException
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * What the image import does with the migrations instead of running them: it only validates, and refuses to start when
 * anything is pending or does not match. The command runs from an operator machine against production, and the release
 * that machine builds may be older or newer than the one production runs, so it must never migrate.
 */
class ValidateOnlyMigrationStrategy : FlywayMigrationStrategy {
    override fun migrate(flyway: Flyway) {
        try {
            flyway.validate()
        } catch (e: FlywayValidateException) {
            throw CommandRefusedException(
                "The database has pending or mismatched migrations; the import does not migrate. " +
                    "Build the image from the release production runs, or deploy the release first, and run the command again.",
                e,
            )
        } catch (e: FlywayException) {
            // Anything else Flyway reports here is the database being unreachable or refusing the login. The cause is not
            // chained: its message can carry the JDBC URL and the credentials embedded in it.
            throw CommandRefusedException(
                "Could not connect to the database; check DB_URL, DB_OWNER_USER and DB_OWNER_PASSWORD. " +
                    "The import did not touch the database.",
            )
        }
    }
}

/** Replaces the default migrate-on-start strategy, only while the import command is on. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = ["catalog.image-import.enabled"], havingValue = "true")
class ImportMigrationGuardConfig {
    @Bean
    fun flywayMigrationStrategy(): FlywayMigrationStrategy = ValidateOnlyMigrationStrategy()
}
