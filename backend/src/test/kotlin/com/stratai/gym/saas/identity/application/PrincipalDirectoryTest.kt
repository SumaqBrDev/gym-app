package com.stratai.gym.saas.identity.application

import com.github.benmanes.caffeine.cache.Ticker
import com.stratai.gym.saas.identity.domain.PrincipalSnapshot
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.GymStatusChanged
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import java.time.Duration
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The principal cache: 60 s TTL, evicted by events, misses are never cached. */
class PrincipalDirectoryTest {
    private val now = AtomicLong()
    private val ticker = Ticker { now.get() }
    private val gym = GymId(UUID.randomUUID())
    private val user = UserId(UUID.randomUUID())
    private var loads = 0
    private val known = mutableMapOf<String, PrincipalSnapshot>()
    private val loader = PrincipalLoader { sub -> loads++; known[sub] }
    private val directory = PrincipalDirectory(loader, ticker)

    private fun snapshot(userId: UserId = user, gymId: GymId? = gym) = PrincipalSnapshot(
        userId, gymId, Role.MEMBER, UserStatus.ACTIVE, false, null, null,
    )

    private fun advance(duration: Duration) = now.addAndGet(duration.toNanos())

    @Test
    fun `a hit is served from the cache until the 60 second TTL passes`() {
        known["sub"] = snapshot()
        directory.resolve("sub")
        advance(Duration.ofSeconds(59))
        directory.resolve("sub")
        assertEquals(1, loads)

        advance(Duration.ofSeconds(2))
        directory.resolve("sub")
        assertEquals(2, loads)
    }

    @Test
    fun `an unmapped subject is not cached, so a user created later is found at once`() {
        assertNull(directory.resolve("sub"))
        known["sub"] = snapshot()
        assertEquals(snapshot(), directory.resolve("sub"))
        assertEquals(2, loads)
    }

    @Test
    fun `GymStatusChanged evicts only the users of that gym`() {
        val other = UserId(UUID.randomUUID())
        known["a"] = snapshot()
        known["b"] = snapshot(userId = other, gymId = GymId(UUID.randomUUID()))
        directory.resolve("a")
        directory.resolve("b")

        directory.on(GymStatusChanged(gym))
        directory.resolve("a")
        directory.resolve("b")

        assertEquals(3, loads)
    }

    @Test
    fun `UserChanged evicts only that user`() {
        val other = UserId(UUID.randomUUID())
        known["a"] = snapshot()
        known["b"] = snapshot(userId = other)
        directory.resolve("a")
        directory.resolve("b")

        directory.on(UserChanged(other))
        directory.resolve("a")
        directory.resolve("b")

        assertEquals(3, loads)
    }
}
