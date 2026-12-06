package com.stratai.gym.saas.db

import java.sql.Connection
import java.sql.DriverManager
import org.flywaydb.core.Flyway
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName

/**
 * Throwaway Postgres migrated exactly like production: Flyway runs as `gym_owner`
 * (which owns every object) and the application connects as the restricted `gym_app` role.
 */
class MigratedDatabase : AutoCloseable {

    private val container = PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
        .withUsername(OWNER_USER)
        .withPassword(OWNER_PASSWORD)
        .withDatabaseName("gym")
        .apply { start() }

    init {
        Flyway.configure()
            .dataSource(container.jdbcUrl, OWNER_USER, OWNER_PASSWORD)
            .load()
            .migrate()
        owner().use { it.createStatement().execute("alter role gym_app password '$APP_PASSWORD'") }
    }

    /** Connection as the migration owner; the owner is a superuser here, so it bypasses RLS. */
    fun owner(): Connection = DriverManager.getConnection(container.jdbcUrl, OWNER_USER, OWNER_PASSWORD)

    /** Connection as the application role, subject to RLS. */
    fun app(): Connection = DriverManager.getConnection(container.jdbcUrl, APP_USER, APP_PASSWORD)

    override fun close() = container.stop()

    private companion object {
        const val OWNER_USER = "gym_owner"
        const val OWNER_PASSWORD = "owner-test-password"
        const val APP_USER = "gym_app"
        const val APP_PASSWORD = "app-test-password"
    }
}
