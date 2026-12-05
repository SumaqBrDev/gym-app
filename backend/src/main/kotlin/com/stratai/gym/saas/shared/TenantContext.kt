package com.stratai.gym.saas.shared

/** Roles a local user can hold; the local database is the source of truth. */
enum class Role { MEMBER, TRAINER, GYM_ADMIN, SUPERADMIN, SYSTEM }

/**
 * Who is acting and for which gym. `gymId` is null only for platform-level roles
 * (SUPERADMIN, SYSTEM) that are not bound to a single tenant.
 */
data class TenantContext(val gymId: GymId?, val userId: UserId?, val role: Role) {
    init {
        require(gymId != null || role == Role.SUPERADMIN || role == Role.SYSTEM) {
            "A gym-scoped role requires a gymId"
        }
    }
}

/** Thread-bound holder for the current [TenantContext]; always cleared after use. */
object TenantContextHolder {
    private val current = ThreadLocal<TenantContext?>()

    fun get(): TenantContext? = current.get()

    fun require(): TenantContext = checkNotNull(current.get()) { "No tenant context bound to this thread" }

    /** Runs [block] with [context] bound and restores the previous value afterwards. */
    fun <T> with(context: TenantContext, block: () -> T): T {
        val previous = current.get()
        current.set(context)
        try {
            return block()
        } finally {
            if (previous == null) current.remove() else current.set(previous)
        }
    }
}
