package com.stratai.gym.saas.core.network.di

import com.stratai.gym.saas.core.network.api.BodyApi
import com.stratai.gym.saas.core.network.api.model.UpdateBodyRequest
import com.stratai.gym.saas.core.network.session.SessionEvents
import com.stratai.gym.saas.core.network.session.TokenProvider
import java.math.BigDecimal
import java.util.UUID
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** The contract types weights and heights as JSON numbers, so the generated client must neither quote nor round them. */
class DecimalSerializationTest {
    private val server = MockWebServer()

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun api(): BodyApi {
        val client = NetworkModule.okHttpClient(TokenProvider { "tok" }, SessionEvents())
        return NetworkModule.apiClient(server.url("/").toString(), client).createService(BodyApi::class.java)
    }

    @Test
    fun `decimals are sent as JSON numbers`() = runTest {
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body("""{"heightCm":null,"startWeightKg":null,"currentWeightKg":null,"targetWeightKg":null}""").build())
        api().updateMemberBody(UUID.randomUUID(), UpdateBodyRequest(heightCm = BigDecimal("175.5"), currentWeightKg = BigDecimal("80")))
        val body = server.takeRequest().body!!.utf8()
        assertEquals("""{"heightCm":175.5,"startWeightKg":null,"currentWeightKg":80,"targetWeightKg":null,"avatarMediaId":null}""", body)
    }

    @Test
    fun `decimals are read from JSON numbers`() = runTest {
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body("""{"heightCm":175.5,"startWeightKg":82,"currentWeightKg":80.25,"targetWeightKg":null}""").build())
        val body = requireNotNull(api().getMemberBody(UUID.randomUUID()).body())
        assertEquals(BigDecimal("175.5"), body.heightCm)
        assertEquals(BigDecimal("80.25"), body.currentWeightKg)
    }
}
