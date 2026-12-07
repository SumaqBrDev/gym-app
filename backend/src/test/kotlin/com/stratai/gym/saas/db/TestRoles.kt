package com.stratai.gym.saas.db

import java.sql.DriverManager
import org.testcontainers.postgresql.PostgreSQLContainer

/** Credentials of the three roles every test database uses, mirroring production. */
object TestRoles {
    const val BOOTSTRAP_USER = "postgres"
    const val BOOTSTRAP_PASSWORD = "bootstrap-test-password"
    const val OWNER_USER = "gym_owner"
    const val OWNER_PASSWORD = "owner-test-password"
    const val APP_USER = "gym_app"
    const val APP_PASSWORD = "app-test-password"

    /**
     * Creates the non-superuser `gym_owner` (LOGIN, CREATEROLE) and hands it the database. This is
     * the only thing the bootstrap superuser does; Flyway then runs as `gym_owner`.
     */
    fun provisionOwner(container: PostgreSQLContainer) {
        DriverManager.getConnection(container.jdbcUrl, BOOTSTRAP_USER, BOOTSTRAP_PASSWORD).use { conn ->
            conn.createStatement().use {
                it.execute("create role $OWNER_USER login createrole nosuperuser password '$OWNER_PASSWORD'")
                it.execute("alter database ${container.databaseName} owner to $OWNER_USER")
            }
        }
    }

    /** Pre-creates the restricted `gym_app` login with a password, exactly as ops would. */
    fun provisionApp(container: PostgreSQLContainer) {
        DriverManager.getConnection(container.jdbcUrl, BOOTSTRAP_USER, BOOTSTRAP_PASSWORD).use { conn ->
            conn.createStatement().use {
                it.execute(
                    "create role $APP_USER login nosuperuser nocreatedb nocreaterole noinherit nobypassrls " +
                        "password '$APP_PASSWORD'",
                )
            }
        }
    }
}
