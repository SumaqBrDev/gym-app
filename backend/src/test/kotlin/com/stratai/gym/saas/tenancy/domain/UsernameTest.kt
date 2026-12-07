package com.stratai.gym.saas.tenancy.domain

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class UsernameTest {

    @Test
    fun `accepts lowercase letters digits and inner hyphens within bounds`() {
        assertEquals("maria-perez", Username.of("maria-perez").value)
        assertEquals("abc", Username.of("abc").value)
        assertEquals("a-1", Username.of("a-1").value)
        assertEquals("a".repeat(30), Username.of("a".repeat(30)).value)
    }

    @Test
    fun `normalizes casing and surrounding whitespace`() {
        assertEquals(Username.of("owner"), Username.of(" Owner "))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "ab", "", "maria_perez", "maria.perez", "maria perez", "maria@perez", "-maria", "maria-", "--a", "a--", "---",
        ],
    )
    fun `rejects malformed usernames`(raw: String) {
        assertFailsWith<IllegalArgumentException> { Username.of(raw) }
    }

    @Test
    fun `rejects usernames longer than 30 characters`() {
        assertFailsWith<IllegalArgumentException> { Username.of("a".repeat(31)) }
        assertFailsWith<IllegalArgumentException> { Username.of("a".repeat(29) + "-") }
    }
}
