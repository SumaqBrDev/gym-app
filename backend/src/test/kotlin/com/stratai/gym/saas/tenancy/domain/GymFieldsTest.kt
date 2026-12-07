package com.stratai.gym.saas.tenancy.domain

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class GymFieldsTest {

    @Test
    fun `a name is trimmed`() {
        assertEquals("Fit Central", GymFields.name("  Fit Central "))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "   "])
    fun `a blank name is rejected`(raw: String) {
        assertFailsWith<IllegalArgumentException> { GymFields.name(raw) }
    }

    @Test
    fun `a name longer than 100 characters is rejected`() {
        assertFailsWith<IllegalArgumentException> { GymFields.name("n".repeat(101)) }
        assertEquals(100, GymFields.name("n".repeat(100)).length)
    }

    @ParameterizedTest
    @ValueSource(strings = ["es", "en", "pt-BR"])
    fun `the supported languages are accepted`(raw: String) {
        assertEquals(raw, GymFields.language(raw))
    }

    @ParameterizedTest
    @ValueSource(strings = ["fr", "pt-br", "PT", ""])
    fun `any other language is rejected`(raw: String) {
        assertFailsWith<IllegalArgumentException> { GymFields.language(raw) }
    }

    @ParameterizedTest
    @ValueSource(strings = ["America/Lima", "America/Sao_Paulo", "UTC"])
    fun `IANA zone identifiers are accepted`(raw: String) {
        assertEquals(raw, GymFields.timezone(raw))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "Mars/Olympus", "+02:00", "GMT+2", "america/lima"])
    fun `anything that is not an IANA zone identifier is rejected`(raw: String) {
        assertFailsWith<IllegalArgumentException> { GymFields.timezone(raw) }
    }
}
