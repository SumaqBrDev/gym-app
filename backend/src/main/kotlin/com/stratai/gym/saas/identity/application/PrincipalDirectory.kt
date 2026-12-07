package com.stratai.gym.saas.identity.application

import com.github.benmanes.caffeine.cache.Caffeine
import com.github.benmanes.caffeine.cache.Ticker
import com.stratai.gym.saas.identity.domain.PrincipalSnapshot
import com.stratai.gym.saas.shared.GymStatusChanged
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserChanged
import java.time.Duration
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/** Outbound port loading the caller of a request. Runs in its own transaction, as the `SYSTEM` role. */
fun interface PrincipalLoader {
    /** The snapshot mapped to a verified Clerk `sub` in any status, or null when no local user has it. */
    fun load(clerkUserId: String): PrincipalSnapshot?
}

/**
 * Resolves the caller of every request from a 60 s cache (design D6). Worst-case staleness after a
 * change nobody announced is the TTL; [GymStatusChanged] and [UserChanged] drop the affected
 * entries once the publishing transaction commits (a rollback evicts nothing; evicting earlier would let
 * a concurrent request re-cache the old row), or at once outside a transaction. Unmapped subjects are never
 * cached, so a user created a moment ago is found.
 */
@Service
class PrincipalDirectory(private val loader: PrincipalLoader, ticker: Ticker) {

    @Autowired
    constructor(loader: PrincipalLoader) : this(loader, Ticker.systemTicker())

    private val cache = Caffeine.newBuilder()
        .expireAfterWrite(TTL)
        .maximumSize(MAX_ENTRIES)
        .ticker(ticker)
        .build<String, PrincipalSnapshot>()

    /**
     * The snapshot for [clerkUserId], or null when it has no local user. The lookup spans tenants,
     * so it binds `SYSTEM` BEFORE the loader's transaction begins (the tenant transaction manager
     * reads the context at that moment).
     */
    fun resolve(clerkUserId: String): PrincipalSnapshot? =
        // asMap().computeIfAbsent, not cache.get(key, loader): a null result is not stored, so misses are never cached
        // (Kotlin also rejects a nullable loader for cache.get).
        cache.asMap().computeIfAbsent(clerkUserId) { TenantContextHolder.with(SYSTEM) { loader.load(it) } }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    fun on(event: GymStatusChanged) {
        cache.asMap().values.removeIf { it.gymId == event.gymId }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    fun on(event: UserChanged) {
        cache.asMap().values.removeIf { it.userId == event.userId }
    }

    private companion object {
        val TTL: Duration = Duration.ofSeconds(60)
        const val MAX_ENTRIES = 10_000L
        val SYSTEM = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)
    }
}
