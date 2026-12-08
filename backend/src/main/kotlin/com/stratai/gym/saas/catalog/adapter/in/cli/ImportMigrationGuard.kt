package com.stratai.gym.saas.catalog.adapter.`in`.cli

import com.stratai.gym.saas.shared.CommandRefusedException
import java.net.ConnectException
import java.net.UnknownHostException
import java.sql.SQLException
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
            throw refusalFor(e)
        }
    }
}

private val sqlStateShape = Regex("[0-9A-Z]{5}")

/**
 * The refusal for a Flyway failure that is not a migration mismatch. It is a connection failure only when the cause
 * chain says so (SQLState class 08 connection or 28 authorization, or an unknown host or refused connection); anything
 * else names only the exception class. The cause is never chained and its text never printed: it can carry the JDBC URL
 * and the credentials embedded in it. The SQLState and the class name are safe and tell DNS, refused and a wrong
 * password apart.
 */
internal fun refusalFor(e: FlywayException): CommandRefusedException {
    val chain = generateSequence<Throwable>(e) { it.cause }.toList()
    val sqlState = chain.filterIsInstance<SQLException>().mapNotNull { it.sqlState }.firstOrNull { sqlStateShape.matches(it) }
    val connection = sqlState?.let { it.startsWith("08") || it.startsWith("28") } == true ||
        chain.any { it is UnknownHostException || it is ConnectException }
    if (!connection) return CommandRefusedException("Flyway validation failed: ${e.javaClass.simpleName}")
    val detail = listOfNotNull(sqlState?.let { "SQLState $it" }, "cause ${chain.last().javaClass.simpleName}").joinToString(", ")
    return CommandRefusedException("Could not connect to the database ($detail); check DB_URL, DB_OWNER_USER and DB_OWNER_PASSWORD.")
}

/** Replaces the default migrate-on-start strategy, only while the import command is on. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = ["catalog.image-import.enabled"], havingValue = "true")
class ImportMigrationGuardConfig {
    @Bean
    fun flywayMigrationStrategy(): FlywayMigrationStrategy = ValidateOnlyMigrationStrategy()
}
