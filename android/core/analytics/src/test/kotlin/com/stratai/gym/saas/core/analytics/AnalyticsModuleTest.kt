package com.stratai.gym.saas.core.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalyticsModuleTest {
    @Test
    fun `a blank api key selects the no-op implementation and never sets the SDK up`() {
        var installed = false

        val analytics = AnalyticsModule.select(apiKey = "  ") {
            installed = true
            RecordingAnalytics()
        }

        assertSame(NoOpAnalytics, analytics)
        assertFalse(installed)
    }

    @Test
    fun `a present api key installs the real implementation`() {
        val real = RecordingAnalytics()

        val analytics = AnalyticsModule.select(apiKey = "phc_key") { real }

        assertSame(real, analytics)
    }

    @Test
    fun `the no-op implementation accepts every call`() {
        NoOpAnalytics.identify("user-1", "gym-1")
        NoOpAnalytics.reset()
        assertTrue(true)
    }

    @Test
    fun `the identify signature carries only opaque ids so no personal data can be sent`() {
        val params = Analytics::class.java.methods.single { it.name == "identify" }.parameterTypes.toList()

        assertTrue(params == listOf(String::class.java, String::class.java))
    }

    @Test
    fun `the sdk is configured for explicit identify only with every automatic capture off`() {
        val config = AnalyticsModule.config("phc_key", "https://eu.i.posthog.com")

        assertEquals("https://eu.i.posthog.com", config.host)
        assertFalse(config.captureScreenViews)
        assertFalse(config.captureDeepLinks)
        assertFalse(config.captureApplicationLifecycleEvents)
        assertFalse(config.sessionReplay)
        assertFalse(config.captureElementInteractions)
        assertFalse(config.captureRageClicks)
        assertFalse(config.captureDeadClicks)
        assertFalse(config.capturePushNotificationSubscriptions)
        assertFalse(config.capturePushNotificationOpened)
    }

    private class RecordingAnalytics : Analytics {
        override fun identify(userId: String, gymId: String?) = Unit

        override fun reset() = Unit
    }
}
