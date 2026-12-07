package com.stratai.gym.saas

import com.stratai.gym.saas.db.TestRoles
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.test.context.DynamicPropertyRegistrar
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName

/**
 * Postgres for Spring context tests, wired like production: Flyway runs as the non-superuser
 * `gym_owner` and the application DataSource connects as `gym_app`. The bootstrap superuser is
 * never handed to the application.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import(ClerkTestConfiguration::class)
class TestcontainersConfiguration {

    @Bean
    fun postgresContainer(): PostgreSQLContainer =
        PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
            .withUsername(TestRoles.BOOTSTRAP_USER)
            .withPassword(TestRoles.BOOTSTRAP_PASSWORD)
            .withDatabaseName("gym")
            .apply {
                start()
                TestRoles.provisionOwner(this)
                // V1 only creates gym_app when missing; production provisions its password out of band.
                TestRoles.provisionApp(this)
            }

    @Bean
    fun databaseProperties(container: PostgreSQLContainer): DynamicPropertyRegistrar =
        DynamicPropertyRegistrar { registry ->
            registry.add("spring.datasource.url", container::getJdbcUrl)
            registry.add("spring.datasource.username") { TestRoles.APP_USER }
            registry.add("spring.datasource.password") { TestRoles.APP_PASSWORD }
            registry.add("spring.flyway.url", container::getJdbcUrl)
            registry.add("spring.flyway.user") { TestRoles.OWNER_USER }
            registry.add("spring.flyway.password") { TestRoles.OWNER_PASSWORD }
            // Test-only tenant table, applied after the production migrations.
            registry.add("spring.flyway.locations") { "classpath:db/migration,classpath:db/testmigration" }
            // One physical connection makes "no leak across pooled transactions" deterministic.
            registry.add("spring.datasource.hikari.maximum-pool-size") { "1" }
        }
}
