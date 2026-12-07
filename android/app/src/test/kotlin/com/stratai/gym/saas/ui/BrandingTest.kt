package com.stratai.gym.saas.ui

import com.stratai.gym.saas.core.auth.Profile
import com.stratai.gym.saas.core.network.api.model.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BrandingTest {
    private fun profile(logoMediaId: String?, logoUrl: String?) = Profile(
        userId = "u", role = Role.MEMBER, locale = "en", gymId = "g", gymName = "Fit", logoMediaId = logoMediaId,
        logoUrl = logoUrl, mustChangePassword = false,
    )

    @Test
    fun `the logo cache key depends on the media id and never on the signed url`() {
        val first = logoCacheKey(profile("media-1", "https://cdn.example.test/logo?sig=a"))
        val second = logoCacheKey(profile("media-1", "https://cdn.example.test/logo?sig=b"))

        assertEquals(first, second)
        assertEquals(false, first!!.contains("sig"))
    }

    @Test
    fun `a replaced logo gets a new key`() {
        assertEquals(false, logoCacheKey(profile("media-1", "u")) == logoCacheKey(profile("media-2", "u")))
    }

    @Test
    fun `a gym without a logo has no key`() {
        assertNull(logoCacheKey(profile(null, null)))
    }
}
