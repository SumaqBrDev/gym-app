package com.stratai.gym.saas.tenancy.domain

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class GymCodeTest {

    @Test
    fun `accepts lowercase alphanumeric codes within bounds`() {
        assertEquals("fitcentral", GymCode.of("fitcentral").value)
        assertEquals("abc", GymCode.of("abc").value)
        assertEquals("a1b2c3d4e5f6g7h8i9j0", GymCode.of("a1b2c3d4e5f6g7h8i9j0").value)
    }

    @Test
    fun `normalizes casing and surrounding whitespace so duplicates are detected in any casing`() {
        assertEquals(GymCode.of("fitcentral"), GymCode.of("  FitCentral "))
    }

    @ParameterizedTest
    @ValueSource(strings = ["fit_central", "ab", "", "a1b2c3d4e5f6g7h8i9j0k","fit-central", "fit central", "gimnasio\u00f1"])
    fun `rejects malformed codes`(raw: String) {
        assertFailsWith<IllegalArgumentException> { GymCode.of(raw) }
    }

    @ParameterizedTest
    @ValueSource(strings = ["platform", "PLATFORM"])
    fun `rejects the reserved platform code`(raw: String) {
        assertFailsWith<IllegalArgumentException> { GymCode.of(raw) }
    }
}
