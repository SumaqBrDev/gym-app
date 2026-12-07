package com.stratai.gym.saas.shared

import java.util.UUID
import org.hibernate.context.spi.CurrentTenantIdentifierResolver

/**
 * Feeds Hibernate's `@TenantId` discriminator from the bound [TenantContext].
 *
 * Hibernate requires a non-null identifier, so a missing context (or a platform role without a
 * gym) resolves to [NO_TENANT], which matches no row: every JPA read returns nothing and every
 * write is rejected by the database. Platform roles that must span tenants use dedicated SQL
 * read models instead of tenant-scoped entities.
 */
class TenantIdentifierResolver : CurrentTenantIdentifierResolver<UUID> {

    override fun resolveCurrentTenantIdentifier(): UUID = TenantContextHolder.get()?.gymId?.value ?: NO_TENANT

    override fun validateExistingCurrentSessions(): Boolean = false

    companion object {
        /** The nil UUID; no gym is ever created with it, so it fails closed. */
        val NO_TENANT: UUID = UUID(0L, 0L)
    }
}
