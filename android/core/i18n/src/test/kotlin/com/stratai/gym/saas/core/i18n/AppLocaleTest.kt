package com.stratai.gym.saas.core.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppLocaleTest {
    @Test
    fun `the contract languages map to themselves`() {
        listOf("en", "es", "pt-BR").forEach { assertEquals(it, AppLocale.tagFor(it)) }
    }

    @Test
    fun `an unknown language has no tag so the default stays`() {
        assertNull(AppLocale.tagFor("fr"))
        assertNull(AppLocale.tagFor(""))
    }
}
