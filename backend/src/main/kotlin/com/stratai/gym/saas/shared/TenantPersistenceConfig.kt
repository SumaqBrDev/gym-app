package com.stratai.gym.saas.shared

import jakarta.persistence.EntityManagerFactory
import org.hibernate.cfg.MultiTenancySettings
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Wires both isolation layers: Hibernate's `@TenantId` resolver and the transaction manager that
 * binds the tenant to Postgres. Declaring the manager replaces Spring Boot's default one.
 */
@Configuration(proxyBeanMethods = false)
class TenantPersistenceConfig {

    @Bean
    fun tenantIdentifierResolver(): TenantIdentifierResolver = TenantIdentifierResolver()

    @Bean
    fun tenantHibernateProperties(resolver: TenantIdentifierResolver): HibernatePropertiesCustomizer =
        HibernatePropertiesCustomizer { it[MultiTenancySettings.MULTI_TENANT_IDENTIFIER_RESOLVER] = resolver }

    @Bean
    fun transactionManager(entityManagerFactory: EntityManagerFactory): TenantJpaTransactionManager =
        TenantJpaTransactionManager(entityManagerFactory)
}
