package com.stratai.gym.saas.core.network.di

import com.stratai.gym.saas.core.network.api.TrainingApi
import com.stratai.gym.saas.core.network.session.SessionEvents
import com.stratai.gym.saas.core.network.session.TokenProvider
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** Goes through a real Retrofit and a fake server: what the generated enums put on the wire. */
class WireEnumConverterFactoryTest {
    private val server = MockWebServer()
    private val member = UUID.fromString("3f2b8c1e-0000-4000-8000-000000000001")

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun api(): TrainingApi {
        val client = NetworkModule.okHttpClient(TokenProvider { "tok" }, SessionEvents())
        return NetworkModule.apiClient(server.url("/").toString(), client).createService(TrainingApi::class.java)
    }

    private fun answer() = MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body("""{"items":[]}""").build()

    @Test
    fun `an enum query goes out as its wire value, not its constant name`() = runTest {
        server.enqueue(answer())

        api().listTrainerMembers(TrainingApi.IncludeListTrainerMembers.MONTHLY_PROGRESS)

        val url = server.takeRequest().url
        assertEquals("/trainer/members", url.encodedPath)
        assertEquals("include=monthlyProgress", url.encodedQuery)
    }

    @Test
    fun `a trainer list that carries a status this build does not know still decodes`() = runTest {
        // Old builds must survive the new UserStatus values: the backend lists only ACTIVE members, but a future
        // response may carry any status and an unknown one must never crash the decode.
        val body = """{"items":[
            {"memberId":"$member","username":"ana","displayName":"Ana","monthlyProgress":null,"status":"AWAITING_APPROVAL"},
            {"memberId":"$member","username":"bea","displayName":"Bea","monthlyProgress":null,"status":"REJECTED"},
            {"memberId":"$member","username":"cat","displayName":"Cat","monthlyProgress":null,"status":"SOMETHING_NEW"}]}"""
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(body).build())

        val response = api().listTrainerMembers(null)

        assertEquals(listOf("ana", "bea", "cat"), response.body()!!.items.map { it.username })
    }

    @Test
    fun `a path and other query parameters are not touched`() = runTest {
        server.enqueue(MockResponse.Builder().code(404).build())

        api().getMemberProgress(member, date = LocalDate.of(2026, 12, 7))

        val url = server.takeRequest().url
        assertEquals("/members/$member/progress", url.encodedPath)
        assertEquals("period=WEEK&date=2026-12-07", url.encodedQuery)
    }
}
