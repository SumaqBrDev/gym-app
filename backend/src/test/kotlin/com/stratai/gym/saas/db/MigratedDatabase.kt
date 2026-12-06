package com.stratai.gym.saas.db

import java.sql.Connection
import java.sql.DriverManager
import org.flywaydb.core.Flyway
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName

/**
 * Throwaway Postgres migrated exactly like production: the container is bootstrapped as the
 * `postgres` superuser, which only provisions a non-superuser `gym_owner` (LOGIN, CREATEROLE) and
 * hands it the database. Flyway then runs as `gym_owner` (which owns every object) and the
 * application connects as the restricted `gym_app` role.
 */
class MigratedDatabase : AutoCloseable {

    private val container = PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
        .withUsername(BOOTSTRAP_USER)
        .withPassword(BOOTSTRAP_PASSWORD)
        .withDatabaseName("gym")
        .apply { start() }

    init {
        DriverManager.getConnection(container.jdbcUrl, BOOTSTRAP_USER, BOOTSTRAP_PASSWORD).use { conn ->
            conn.createStatement().use {
                it.execute("create role $OWNER_USER login createrole nosuperuser password '$OWNER_PASSWORD'")
                it.execute("alter database gym owner to $OWNER_USER")
            }
        }
        Flyway.configure()
            .dataSource(container.jdbcUrl, OWNER_USER, OWNER_PASSWORD)
            .load()
            .migrate()
        owner().use { it.createStatement().execute("alter role gym_app password '$APP_PASSWORD'") }
    }

    /** Connection as the migration owner, a plain non-superuser role that is itself subject to RLS. */
    fun owner(): Connection = DriverManager.getConnection(container.jdbcUrl, OWNER_USER, OWNER_PASSWORD)

    /** Owner connection acting as the platform `SYSTEM` role, the only way the owner may write tenant rows. */
    fun system(): Connection = owner().also { conn ->
        conn.prepareStatement("select set_config('app.role', 'SYSTEM', false)").use { it.execute() }
    }

    /** Connection as the application role, subject to RLS. */
    fun app(): Connection = DriverManager.getConnection(container.jdbcUrl, APP_USER, APP_PASSWORD)

    override fun close() = container.stop()

    private companion object {
        const val BOOTSTRAP_USER = "postgres"
        const val BOOTSTRAP_PASSWORD = "bootstrap-test-password"
        const val OWNER_USER = "gym_owner"
        const val OWNER_PASSWORD = "owner-test-password"
        const val APP_USER = "gym_app"
        const val APP_PASSWORD = "app-test-password"
    }
}
