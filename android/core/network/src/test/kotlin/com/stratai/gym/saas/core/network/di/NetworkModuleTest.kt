package com.stratai.gym.saas.core.network.di

import com.stratai.gym.saas.core.network.api.IdentityApi
import com.stratai.gym.saas.core.network.api.model.Me
import com.stratai.gym.saas.core.network.session.BlockReason
import com.stratai.gym.saas.core.network.session.SessionEvent
import com.stratai.gym.saas.core.network.session.SessionEvents
import com.stratai.gym.saas.core.network.session.TokenProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** Exercises the real generated client through the same wiring the app uses, against a fake server. */
class NetworkModuleTest {
    private val server = MockWebServer()
    private val events = SessionEvents()

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun identityApi(): IdentityApi {
        val client = NetworkModule.okHttpClient(TokenProvider { "tok-123" }, events)
        val apiClient = NetworkModule.apiClient(server.url("/").toString(), client)
        return NetworkModule.identityApi(apiClient)
    }

    @Test
    fun `the generated client sends the token and decodes the contract response`() = runTest {
        server.enqueue(
            MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
                .body("""{"id":"3f2b8c1e-0000-4000-8000-000000000001","role":"MEMBER","locale":"pt-BR","displayName":"Ana"}""")
                .build(),
        )
        val me: Me = requireNotNull(identityApi().getMe().body())
        assertEquals("Ana", me.displayName)
        assertEquals(Me.Locale.PT_MINUS_BR, me.locale)
        assertEquals("Bearer tok-123", server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `a blocked response reaches the session events through the generated client`() = runTest {
        server.enqueue(
            MockResponse.Builder().code(403).addHeader("Content-Type", "application/problem+json")
                .body("""{"type":"about:blank","title":"Gym expired","status":403,"code":"GYM_EXPIRED"}""").build(),
        )
        var received: SessionEvent? = null
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { received = events.events.first() }
        assertEquals(403, identityApi().getMe().code())
        job.join()
        assertEquals(SessionEvent.Blocked(BlockReason.GYM_EXPIRED), received)
    }
}
