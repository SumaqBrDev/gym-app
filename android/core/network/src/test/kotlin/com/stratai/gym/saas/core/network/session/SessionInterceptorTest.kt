package com.stratai.gym.saas.core.network.session

import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class SessionInterceptorTest {
    private val server = MockWebServer()
    private val events = SessionEvents()
    private var token: String? = "tok-123"
    private var tokenFailure: RuntimeException? = null

    private val client by lazy {
        val provider = TokenProvider {
            tokenFailure?.let { throw it }
            token
        }
        OkHttpClient.Builder().addInterceptor(SessionInterceptor(provider, events)).build()
    }

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun call(path: String = "/me") = client.newCall(Request.Builder().url(server.url(path)).build()).execute()

    private fun problem(status: Int, code: String, body: String? = null) = MockResponse.Builder()
        .code(status)
        .addHeader("Content-Type", "application/problem+json")
        .body(body ?: """{"type":"about:blank","title":"t","status":$status,"code":"$code"}""")
        .build()

    @Test
    fun `attaches the bearer token supplied by the provider`() {
        server.enqueue(MockResponse.Builder().code(200).body("{}").build())
        call().close()
        assertEquals("Bearer tok-123", server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `the public registration call never carries the session token and does not even ask for it`() {
        var asked = false
        val spying = OkHttpClient.Builder().addInterceptor(SessionInterceptor(TokenProvider { asked = true; token }, events)).build()
        server.enqueue(MockResponse.Builder().code(201).body("{}").build())

        spying.newCall(Request.Builder().url(server.url("/registrations")).post(okhttp3.RequestBody.EMPTY).build()).execute().close()

        assertNull(server.takeRequest().headers["Authorization"])
        assertEquals(false, asked)
    }

    @Test
    fun `another path ending in registrations still carries the token whatever the method`() {
        server.enqueue(MockResponse.Builder().code(200).body("{}").build())
        server.enqueue(MockResponse.Builder().code(200).body("{}").build())
        call("/gym/registrations").close()
        client.newCall(Request.Builder().url(server.url("/gym/registrations")).post(okhttp3.RequestBody.EMPTY).build()).execute().close()
        assertEquals("Bearer tok-123", server.takeRequest().headers["Authorization"])
        assertEquals("Bearer tok-123", server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `a GET of the registrations path keeps the token`() {
        server.enqueue(MockResponse.Builder().code(200).body("{}").build())
        call("/registrations").close()
        assertEquals("Bearer tok-123", server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `with a base path only the registrations path under it is public`() {
        val based = OkHttpClient.Builder().addInterceptor(SessionInterceptor(TokenProvider { token }, events, basePath = "/api/v1/")).build()
        server.enqueue(MockResponse.Builder().code(201).body("{}").build())
        server.enqueue(MockResponse.Builder().code(201).body("{}").build())

        based.newCall(Request.Builder().url(server.url("/api/v1/registrations")).post(okhttp3.RequestBody.EMPTY).build()).execute().close()
        based.newCall(Request.Builder().url(server.url("/registrations")).post(okhttp3.RequestBody.EMPTY).build()).execute().close()

        assertNull(server.takeRequest().headers["Authorization"])
        assertEquals("Bearer tok-123", server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `sends the request without credentials when there is no token`() {
        token = null
        server.enqueue(MockResponse.Builder().code(200).body("{}").build())
        call().close()
        assertNull(server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `wraps a failing token provider in an IOException so the call fails cleanly`() {
        tokenFailure = IllegalStateException("clerk not ready")
        assertThrows(IOException::class.java) { call() }
    }

    @Test
    fun `fails the call with an IOException when the token provider is too slow`() {
        val slow = TokenProvider {
            delay(60_000)
            "late"
        }
        val slowClient = OkHttpClient.Builder()
            .addInterceptor(SessionInterceptor(slow, events, tokenTimeoutMillis = 50))
            .build()
        val failure = assertThrows(IOException::class.java) {
            slowClient.newCall(Request.Builder().url(server.url("/me")).build()).execute()
        }
        assertEquals(0, server.requestCount)
        assertEquals(true, failure.message!!.contains("timed out"))
    }

    @Test
    fun `maps 401 to an unauthenticated event and returns the response untouched`() = runTest {
        server.enqueue(problem(401, "UNAUTHENTICATED"))
        val received = collectEvents { call().use { assertEquals(401, it.code) } }
        assertEquals(listOf<SessionEvent>(SessionEvent.Unauthenticated), received)
    }

    @Test
    fun `maps each blocking 403 code to its event`() = runTest {
        val expected = mapOf(
            "GYM_INACTIVE" to SessionEvent.Blocked(BlockReason.GYM_INACTIVE),
            "GYM_EXPIRED" to SessionEvent.Blocked(BlockReason.GYM_EXPIRED),
            "USER_DISABLED" to SessionEvent.Blocked(BlockReason.USER_DISABLED),
            "ACCOUNT_PENDING_APPROVAL" to SessionEvent.Blocked(BlockReason.ACCOUNT_PENDING_APPROVAL),
            "ACCOUNT_REJECTED" to SessionEvent.Blocked(BlockReason.ACCOUNT_REJECTED),
            "PASSWORD_CHANGE_REQUIRED" to SessionEvent.PasswordChangeRequired,
            "MEMBERSHIP_EXPIRED" to SessionEvent.MembershipExpired,
        )
        expected.forEach { (code, event) ->
            server.enqueue(problem(403, code))
            val received = collectEvents { call().close() }
            assertEquals("event for $code", listOf(event), received)
        }
    }

    @Test
    fun `keeps the problem body readable for the caller after mapping it`() = runTest {
        server.enqueue(problem(403, "GYM_EXPIRED"))
        collectEvents {
            call().use { assertEquals(true, it.body.string().contains("GYM_EXPIRED")) }
        }
    }

    @Test
    fun `emits nothing for a plain refusal an unknown code a malformed body or a success`() = runTest {
        server.enqueue(problem(403, "FORBIDDEN"))
        server.enqueue(problem(403, "SOMETHING_NEW"))
        server.enqueue(problem(403, "", body = "not json"))
        server.enqueue(MockResponse.Builder().code(403).body("""{"code":"GYM_EXPIRED"}""").build())
        server.enqueue(MockResponse.Builder().code(200).body("{}").build())
        val received = collectEvents { repeat(5) { call().close() } }
        assertEquals(emptyList<SessionEvent>(), received)
    }

    @Test
    fun `reads at most a bounded prefix of an oversized problem body`() = runTest {
        val padding = "x".repeat(200_000)
        server.enqueue(problem(403, "GYM_EXPIRED", body = """{"code":"GYM_EXPIRED","detail":"$padding"}"""))
        val received = collectEvents { call().close() }
        assertEquals(emptyList<SessionEvent>(), received)
    }

    /** Runs [block] while recording every event published during it. */
    private fun TestScope.collectEvents(block: () -> Unit): List<SessionEvent> {
        val received = mutableListOf<SessionEvent>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { events.events.toList(received) }
        block()
        job.cancel()
        return received
    }
}
