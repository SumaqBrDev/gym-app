package com.stratai.gym.saas.shared

import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class TenantContextTest {
    private val gym = GymId(UUID.randomUUID())
    private val user = UserId(UUID.randomUUID())

    @Test
    fun `gym-scoped role without gym is rejected`() {
        assertFailsWith<IllegalArgumentException> { TenantContext(null, user, Role.MEMBER) }
    }

    @Test
    fun `platform roles may omit the gym`() {
        assertNull(TenantContext(null, user, Role.SUPERADMIN).gymId)
    }

    @Test
    fun `holder binds the context for the block and clears it afterwards`() {
        val context = TenantContext(gym, user, Role.TRAINER)
        val seen = TenantContextHolder.with(context) { TenantContextHolder.require() }
        assertEquals(context, seen)
        assertNull(TenantContextHolder.get())
    }

    @Test
    fun `holder restores the previous context when nested`() {
        val outer = TenantContext(gym, user, Role.MEMBER)
        val inner = TenantContext(gym, user, Role.GYM_ADMIN)
        TenantContextHolder.with(outer) {
            TenantContextHolder.with(inner) { assertEquals(inner, TenantContextHolder.require()) }
            assertEquals(outer, TenantContextHolder.require())
        }
    }

    @Test
    fun `holder is cleared even when the block throws`() {
        runCatching { TenantContextHolder.with(TenantContext(gym, user, Role.MEMBER)) { error("boom") } }
        assertNull(TenantContextHolder.get())
    }

    @Test
    fun `holder restores the previous context when a nested block throws`() {
        val outer = TenantContext(gym, user, Role.MEMBER)
        TenantContextHolder.with(outer) {
            runCatching { TenantContextHolder.with(TenantContext(gym, user, Role.GYM_ADMIN)) { error("boom") } }
            assertEquals(outer, TenantContextHolder.require())
        }
        assertNull(TenantContextHolder.get())
    }
}
